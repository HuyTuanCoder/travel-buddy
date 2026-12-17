"""
Tests for one chat turn in the Celery worker: how LangGraph events become what the browser sees,
how a crashed thread recovers, and what the outer boundary guarantees when the agent fails.
"""

import json
import sys
from types import SimpleNamespace

import pytest
from langchain_core.messages import AIMessage, AIMessageChunk, ToolMessage

import src.core.config as core_config
import src.core.error_handlers as error_handlers
import src.core.langfuse_compat as langfuse_compat
import src.core.telemetry as telemetry
import src.workers.itinerary_tasks as itinerary_tasks
from src.agent.tools.draft import draft_add_stop
from src.core.error_handlers import celery_agent_boundary
from src.core.session import chat_thread_id
from src.exceptions.agent import GraphStateError

TRIP = "11111111-1111-1111-1111-111111111111"
USER = "22222222-2222-2222-2222-222222222222"


class FakeStreamer:
    """Records everything the turn sends to the browser, in order."""

    def __init__(self, pubsub_channel: str = "stream:test"):
        self.pubsub_channel = pubsub_channel
        self.sent: list[tuple] = []

    async def stream_token(self, token):
        self.sent.append(("token", token))

    async def stream_thought(self, thought):
        self.sent.append(("thought", thought))

    async def stream_tool_start(self, name, args=None):
        self.sent.append(("tool_start", name))

    async def stream_tool_result(self, name, content, status="SUCCESS"):
        self.sent.append(("tool_result", name, status))

    async def stream_draft_update(self, action):
        self.sent.append(("draft_update", action))

    async def finish(self):
        self.sent.append(("done",))


class FakeCheckpointer:
    """Stands in for AsyncPostgresSaver, so no database (or libpq) is needed."""

    final_state: dict | None = None

    @classmethod
    def from_conn_string(cls, _conn_string):
        return cls()

    async def __aenter__(self):
        return self

    async def __aexit__(self, *_exc):
        return False

    async def aget(self, _config):
        return FakeCheckpointer.final_state


@pytest.fixture
def fake_checkpointer(monkeypatch: pytest.MonkeyPatch):
    FakeCheckpointer.final_state = None
    monkeypatch.setitem(
        sys.modules, "langgraph.checkpoint.postgres.aio", SimpleNamespace(AsyncPostgresSaver=FakeCheckpointer)
    )
    return FakeCheckpointer


class FakeGraph:
    """A compiled graph that replays scripted events and checkpoint states."""

    def __init__(self, events=(), states=(), history=()):
        self.events = list(events)
        self.states = list(states)
        self.history = list(history)
        self.streamed_with: dict = {}

    async def aget_state(self, _config):
        return self.states.pop(0)

    async def aget_state_history(self, _config):
        for state in self.history:
            yield state

    async def astream_events(self, inputs, config, version):
        self.streamed_with = {"inputs": inputs, "config": config}
        for event in self.events:
            yield event


def _state(next_nodes=(), config=None, messages=()):
    return SimpleNamespace(next=tuple(next_nodes), config=config, values={"messages": list(messages)})


def _token(node: str, text: str) -> dict:
    return {"event": "on_chat_model_stream", "metadata": {"langgraph_node": node}, "data": {"chunk": AIMessageChunk(content=text)}}


def _tool_end(name: str, content: str) -> dict:
    return {
        "event": "on_tool_end",
        "name": name,
        "metadata": {"langgraph_node": "tools"},
        "data": {"output": ToolMessage(content=content, name=name, tool_call_id="call-1")},
    }


@pytest.fixture
def worker(monkeypatch: pytest.MonkeyPatch, fake_checkpointer):
    """Runs the turn body (without the outer boundary) against a scripted graph."""
    flushed: list[bool] = []
    published: list[tuple] = []

    class _Handler:
        def flush(self):
            flushed.append(True)

    async def _publish_event(channel, kind, content):
        published.append((channel, kind, content))

    monkeypatch.setattr(langfuse_compat, "CallbackHandler", _Handler)
    monkeypatch.setattr(itinerary_tasks, "publish_event", _publish_event)

    async def run(graph: FakeGraph, draft=None):
        monkeypatch.setattr(itinerary_tasks, "build_graph", lambda _checkpointer: graph)
        streamer = FakeStreamer()
        await itinerary_tasks._run_chat.__wrapped__(TRIP, "Plan Kyoto", USER, "corr-1", draft, streamer)
        return SimpleNamespace(sent=streamer.sent, published=published, flushed=flushed)

    return run


async def test_a_turn_streams_the_reply_the_reasoning_and_each_draft_change(worker):
    added = draft_add_stop.invoke(
        {"day_number": 1, "google_place_id": "ChIJ-tea", "name": "Tea House", "stop_type": "RESTAURANT"}
    )
    graph = FakeGraph(
        events=[
            _token("router", "TRAVEL_PLANNING"),  # internal node: never shown
            _token("executor", "Looking for "),
            _token("executor", "tea houses"),
            {"event": "on_chat_model_end", "metadata": {"langgraph_node": "executor"}, "data": {}},
            {"event": "on_tool_start", "name": "draft_add_stop", "metadata": {}, "data": {}},
            _tool_end("draft_add_stop", added),
            _tool_end("search_web", "[]"),
            _tool_end("find_and_register_place", "Error: GOOGLE_MAPS_API_KEY environment variable is missing."),
            _token("speaker", "Added "),
            _token("speaker", "a tea house."),
        ],
        states=[_state(), _state()],
    )

    result = await worker(graph, draft={"itinerary": {"days": []}, "metadata": {"ChIJ-x": "MODIFIED"}})

    assert result.sent == [
        ("thought", "AI is processing your request..."),
        # The executor's text is buffered and shown once as reasoning, not as reply tokens
        ("thought", "Looking for tea houses"),
        ("tool_start", "draft_add_stop"),
        ("draft_update", json.loads(added)),
        ("tool_result", "draft_add_stop", "SUCCESS"),
        # An empty result or an "Error:" string is reported as a failed action
        ("tool_result", "search_web", "FAILED"),
        ("tool_result", "find_and_register_place", "FAILED"),
        ("token", "Added "),
        ("token", "a tea house."),
    ]
    # The browser's workspace and the user's own edits are handed to the graph
    assert graph.streamed_with["inputs"]["itinerary_draft"] == {"days": []}
    assert graph.streamed_with["inputs"]["user_modifications"] == {"ChIJ-x": "MODIFIED"}
    assert graph.streamed_with["config"]["configurable"]["thread_id"] == chat_thread_id(TRIP, USER)
    assert result.published == []
    assert result.flushed == [True]


async def test_a_thread_that_crashed_mid_run_resumes_from_its_last_healthy_checkpoint(worker):
    healthy = {"configurable": {"thread_id": chat_thread_id(TRIP, USER), "checkpoint_id": "healthy-1"}}
    graph = FakeGraph(
        states=[_state(next_nodes=["executor"]), _state()],
        history=[_state(next_nodes=["tools"], config={"configurable": {"checkpoint_id": "broken"}}), _state(config=healthy)],
    )

    await worker(graph)

    assert graph.streamed_with["config"] == healthy


async def test_a_thread_with_no_healthy_checkpoint_starts_over_on_a_fresh_thread(worker):
    graph = FakeGraph(
        states=[_state(next_nodes=["executor"]), _state()],
        history=[_state(next_nodes=["executor"]), _state(next_nodes=["tools"])],
    )

    await worker(graph)

    thread_id = graph.streamed_with["config"]["configurable"]["thread_id"]
    assert thread_id.startswith(f"{chat_thread_id(TRIP, USER)}-reset-")
    # The person keeps their stream: progress still goes to their own channel
    assert graph.streamed_with["config"]["configurable"]["user_id"] == USER


async def test_a_run_paused_before_tools_tells_the_browser_which_tools_wait_for_approval(worker):
    waiting = AIMessage(content="", tool_calls=[{"id": "c1", "name": "draft_add_day", "args": {"day_number": 2}}])
    graph = FakeGraph(states=[_state(), _state(next_nodes=["tools"], messages=[waiting])])

    result = await worker(graph)

    assert result.published == [
        ("stream:test", "tool_call", json.dumps([{"name": "draft_add_day", "args": {"day_number": 2}}]))
    ]


# ---------------------------------------------------------------------------
# The outer Celery boundary
# ---------------------------------------------------------------------------


@pytest.fixture
def boundary(monkeypatch: pytest.MonkeyPatch, fake_checkpointer):
    """Wires the boundary to in-memory fakes and returns what it saved and sent."""
    streamers: list[FakeStreamer] = []
    saved: list[tuple] = []

    def _make_streamer(channel):
        streamers.append(FakeStreamer(channel))
        return streamers[-1]

    async def _append(trip_id, user_id, delta):
        saved.append((trip_id, user_id, delta))

    async def _close_redis():
        return None

    monkeypatch.setattr(error_handlers, "AgentStreamer", _make_streamer)
    monkeypatch.setattr(error_handlers, "_atomic_db_append", _append)
    monkeypatch.setattr(telemetry, "close_telemetry_redis", _close_redis)
    return SimpleNamespace(streamers=streamers, saved=saved, checkpointer=fake_checkpointer)


def _fallback_llm(monkeypatch: pytest.MonkeyPatch, reply=None, error=None):
    class _Llm:
        async def ainvoke(self, _messages, config=None):
            if error:
                raise error
            return AIMessage(content=reply)

    monkeypatch.setattr(core_config, "get_llm", lambda **_kwargs: _Llm())


@pytest.mark.parametrize("crash", [GraphStateError("validator node crashed"), RuntimeError("redis went away")])
async def test_a_crashed_turn_streams_an_apology_saves_both_messages_and_unlocks_the_chat(
    monkeypatch: pytest.MonkeyPatch, boundary, crash
):
    _fallback_llm(monkeypatch, reply="Sorry, something broke while planning Kyoto.")

    @celery_agent_boundary
    async def crashing_turn(*_args):
        raise crash

    await crashing_turn(TRIP, "Plan Kyoto", USER, "corr-1", None)

    (streamer,) = boundary.streamers
    assert streamer.pubsub_channel == f"stream:{chat_thread_id(TRIP, USER)}"
    assert streamer.sent == [("token", "Sorry, something broke while planning Kyoto."), ("done",)]
    ((trip_id, user_id, delta),) = boundary.saved
    assert (trip_id, user_id) == (TRIP, USER)
    assert [(m["role"], m["content"]) for m in delta] == [
        ("user", "Plan Kyoto"),
        ("agent", "Sorry, something broke while planning Kyoto."),
    ]


async def test_when_the_fallback_model_also_fails_the_user_still_gets_a_fixed_apology(
    monkeypatch: pytest.MonkeyPatch, boundary
):
    _fallback_llm(monkeypatch, error=TimeoutError("vertex timed out"))

    @celery_agent_boundary
    async def crashing_turn(*_args):
        raise GraphStateError("boom")

    await crashing_turn(TRIP, "Plan Kyoto", USER, "corr-1", None)

    apology = boundary.saved[0][2][1]["content"]
    assert apology.startswith("I'm so sorry")
    assert boundary.streamers[0].sent == [("token", apology), ("done",)]


async def test_a_successful_turn_saves_the_final_reply_from_the_checkpoint(boundary):
    boundary.checkpointer.final_state = {
        "channel_values": {"messages": [AIMessage(content="Thinking", id="m0"), AIMessage(content="Day 1 is ready.", id="m1")]}
    }

    @celery_agent_boundary
    async def turn(*_args):
        return "ok"

    assert await turn(TRIP, "Plan Kyoto", USER, "corr-1", None) == "ok"

    delta = boundary.saved[0][2]
    assert delta[1] == {"id": "m1", "role": "agent", "content": "Day 1 is ready."}
    assert boundary.streamers[0].sent == [("done",)]


async def test_a_failed_history_save_never_leaves_the_chat_locked(monkeypatch: pytest.MonkeyPatch, boundary):
    _fallback_llm(monkeypatch, reply="Sorry.")

    async def _db_down(*_args):
        raise ConnectionError("postgres is down")

    monkeypatch.setattr(error_handlers, "_atomic_db_append", _db_down)

    @celery_agent_boundary
    async def crashing_turn(*_args):
        raise GraphStateError("boom")

    await crashing_turn(TRIP, "Plan Kyoto", USER, "corr-1", None)

    assert boundary.streamers[0].sent[-1] == ("done",)
