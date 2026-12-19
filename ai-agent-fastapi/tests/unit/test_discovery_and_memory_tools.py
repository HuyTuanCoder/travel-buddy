"""
Tests for the tools that reach outside the agent: web search, page reading, Google Maps place
registration and long-term memory search. Every external service is replaced by an in-memory fake.
"""

import json
import sys
from types import SimpleNamespace

import grpc
import pytest
import requests
from langchain_core.messages import AIMessage, HumanMessage
from fastapi import FastAPI
from fastapi.testclient import TestClient

import src.agent.tools.discovery as discovery
import src.agent.tools.memory as memory_tool
import src.api.chat_routes as chat_routes
from src.agent.tools.discovery import find_and_register_place, read_webpage, search_web
from src.agent.tools.memory import search_past_conversations
from tests.conftest import RecordingTask

UNREACHABLE = "[System] Fatal API Error"


class _Response:
    def __init__(self, payload=None, text=""):
        self._payload = payload
        self.text = text

    def raise_for_status(self):
        return None

    def json(self):
        return self._payload


# ---------------------------------------------------------------------------
# search_web
# ---------------------------------------------------------------------------


def test_search_web_lists_the_top_results_with_title_url_and_snippet(monkeypatch: pytest.MonkeyPatch):
    sent: list[dict] = []

    def _post(url, json, timeout):
        sent.append(json)
        return _Response({"results": [
            {"title": "Kinkaku-ji hours", "url": "https://a.example", "content": "Open 9:00-17:00"},
            {"url": "https://b.example"},
        ]})

    monkeypatch.setattr(discovery.requests, "post", _post)

    result = search_web.invoke({"query": "Kinkaku-ji opening hours"})

    assert sent[0]["query"] == "Kinkaku-ji opening hours"
    assert sent[0]["max_results"] == 5
    assert "[1] Kinkaku-ji hours\nURL: https://a.example\nSnippet: Open 9:00-17:00" in result
    assert "[2] No Title\nURL: https://b.example\nSnippet: No snippet" in result


def test_search_web_says_so_when_nothing_is_found_or_no_key_is_set(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(discovery.requests, "post", lambda *_a, **_k: _Response({"results": []}))
    assert search_web.invoke({"query": "x"}) == "No search results found."

    monkeypatch.setattr(discovery.settings, "TAVILY_API_KEY", "")
    assert search_web.invoke({"query": "x"}).startswith("Error: TAVILY_API_KEY")


def test_search_web_tells_the_agent_to_stop_retrying_when_the_service_is_down(monkeypatch: pytest.MonkeyPatch):
    def _down(*_args, **_kwargs):
        raise requests.ConnectionError("tavily unreachable")

    monkeypatch.setattr(discovery.requests, "post", _down)

    result = search_web.invoke({"query": "x"})

    assert result.startswith(UNREACHABLE)
    assert "Do NOT attempt to call this tool again" in result


# ---------------------------------------------------------------------------
# read_webpage
# ---------------------------------------------------------------------------


def test_read_webpage_summarises_the_page_instead_of_returning_it_whole(monkeypatch: pytest.MonkeyPatch):
    fetched: list[str] = []
    prompts: list[list] = []

    def _get(url, timeout):
        fetched.append(url)
        return _Response(text="x" * 60_000)

    class _Summariser:
        def invoke(self, messages):
            prompts.append(messages)
            return AIMessage(content="Tickets cost 500 yen.")

    monkeypatch.setattr(discovery.requests, "get", _get)
    monkeypatch.setattr(discovery, "get_llm", lambda **_kwargs: _Summariser())

    result = read_webpage.invoke({"url": "https://kinkaku-ji.example", "extraction_goal": "ticket prices"})

    assert fetched == ["https://r.jina.ai/https://kinkaku-ji.example"]
    system, page = prompts[0]
    assert "ticket prices" in system.content
    # A huge page is cut to 50,000 characters before it reaches the model
    assert isinstance(page, HumanMessage)
    assert page.content == "WEBPAGE CONTENT:\n" + "x" * 50_000
    assert result == "Extracted Data from https://kinkaku-ji.example:\nTickets cost 500 yen."


# ---------------------------------------------------------------------------
# find_and_register_place
# ---------------------------------------------------------------------------


class _FakeChannel:
    def __enter__(self):
        return self

    def __exit__(self, *_exc):
        return False


@pytest.fixture
def maps(monkeypatch: pytest.MonkeyPatch):
    """Fakes Google Maps and the Location Service gRPC stub; returns what was registered."""
    state = SimpleNamespace(results=[], registered=[], grpc_error=None)

    class _Client:
        def __init__(self, key):
            pass

        def places(self, query):
            return {"results": state.results}

    class _Stub:
        def __init__(self, _channel):
            pass

        def AddLocation(self, request, timeout):
            if state.grpc_error:
                raise state.grpc_error
            state.registered.append(request.google_place_id)

    monkeypatch.setattr(discovery.googlemaps, "Client", _Client)
    monkeypatch.setattr(discovery.grpc, "insecure_channel", lambda _url: _FakeChannel())
    monkeypatch.setattr(discovery.location_pb2_grpc, "LocationGrpcServiceStub", _Stub)
    return state


def test_find_and_register_place_registers_the_top_match_and_returns_its_place_id(maps):
    maps.results = [
        {"place_id": "ChIJ-top", "name": "Ippudo", "formatted_address": "Shibuya, Tokyo"},
        {"place_id": "ChIJ-second", "name": "Ichiran"},
    ]

    result = find_and_register_place.invoke({"query": "ramen near Shibuya"})

    assert maps.registered == ["ChIJ-top"]
    assert result.startswith("SUCCESS: 'Ippudo' at 'Shibuya, Tokyo'")
    assert "google_place_id: 'ChIJ-top'" in result


def test_find_and_register_place_registers_nothing_when_maps_finds_nothing(maps):
    result = find_and_register_place.invoke({"query": "nowhere"})

    assert result == "No Google Maps results found for 'nowhere'. Try a different search."
    assert maps.registered == []


def test_find_and_register_place_reports_an_unreachable_location_service(maps):
    class _Unavailable(grpc.RpcError):
        pass

    maps.results = [{"place_id": "ChIJ-top", "name": "Ippudo"}]
    maps.grpc_error = _Unavailable()

    assert find_and_register_place.invoke({"query": "ramen"}).startswith(UNREACHABLE)


# ---------------------------------------------------------------------------
# search_past_conversations
# ---------------------------------------------------------------------------


@pytest.fixture
def memories(monkeypatch: pytest.MonkeyPatch):
    state = SimpleNamespace(found=[], searches=[])

    def _search(vector, user_id, limit, time_range_days):
        state.searches.append({"user_id": user_id, "limit": limit, "time_range_days": time_range_days})
        return state.found

    monkeypatch.setattr(memory_tool, "embed_text", lambda _text: [0.1, 0.2])
    monkeypatch.setattr(memory_tool, "search_memories", _search)
    return state


def test_memory_search_is_scoped_to_the_person_asking_and_lists_what_it_found(memories):
    memories.found = [
        {"category": "GENERAL_MEMORY", "raw_quote": "We got lost in Gion last year"},
        {"category": "DIETARY", "permanence": "PERMANENT", "topic": "vegetarian", "sentiment": "strict", "raw_quote": "I don't eat meat"},
    ]

    result = search_past_conversations.invoke(
        {"semantic_query": "food", "time_range_days": 3}, config={"configurable": {"user_id": "user-7"}}
    )

    assert memories.searches == [{"user_id": "user-7", "limit": 3, "time_range_days": 3}]
    assert json.loads(result) == [
        "- Relevant Past Story: We got lost in Gion last year",
        "- PERMANENT Constraint (DIETARY): vegetarian. User Sentiment: strict. Raw quote: 'I don't eat meat'",
    ]


def test_memory_search_returns_an_empty_list_when_nothing_matches(memories):
    assert search_past_conversations.invoke({"semantic_query": "food"}, config={"configurable": {"user_id": "u"}}) == "[]"


# ---------------------------------------------------------------------------
# POST /chat/finalize
# ---------------------------------------------------------------------------


def _finalize(monkeypatch: pytest.MonkeyPatch, checkpoint) -> list[dict]:
    """Calls the finalize route with a stored checkpoint and returns the extraction jobs it queued."""
    queued: list[dict] = []

    class _Saver:
        @classmethod
        def from_conn_string(cls, _conn):
            return cls()

        async def __aenter__(self):
            return self

        async def __aexit__(self, *_exc):
            return False

        async def aget_tuple(self, _config):
            return SimpleNamespace(checkpoint=checkpoint) if checkpoint else None

    async def _allowed(_trip_id, _user_id):
        return None

    import src.workers.memory_tasks as memory_tasks

    monkeypatch.setitem(sys.modules, "langgraph.checkpoint.postgres.aio", SimpleNamespace(AsyncPostgresSaver=_Saver))
    monkeypatch.setattr(chat_routes, "verify_ai_access", _allowed)
    monkeypatch.setattr(memory_tasks, "process_evicted_memory", RecordingTask(queued))

    app = FastAPI()
    app.include_router(chat_routes.router, prefix="/ai")
    trip_id, user_id = "11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222"
    res = TestClient(app).post("/ai/chat/finalize", json={"trip_id": trip_id}, headers={"X-User-Id": user_id})
    assert res.status_code == 202
    return queued


def test_leaving_a_trip_queues_the_chats_text_for_memory_extraction(monkeypatch: pytest.MonkeyPatch):
    messages = [
        HumanMessage(content="I'm vegetarian"),
        AIMessage(content=[{"type": "text", "text": "multi-part content is skipped"}]),
        AIMessage(content="Noted, no meat."),
    ]

    queued = _finalize(monkeypatch, {"channel_values": {"messages": messages}})

    assert queued == [{
        "messages": ["I'm vegetarian", "Noted, no meat."],
        "user_id": "22222222-2222-2222-2222-222222222222",
        "trip_id": "11111111-1111-1111-1111-111111111111",
    }]


def test_leaving_a_trip_with_no_chat_yet_queues_nothing(monkeypatch: pytest.MonkeyPatch):
    assert _finalize(monkeypatch, None) == []
    assert _finalize(monkeypatch, {"channel_values": {"messages": []}}) == []
