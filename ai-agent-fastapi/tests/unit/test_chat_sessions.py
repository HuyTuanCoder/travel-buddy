"""
One chat per person per trip: the thread, the stream channel and the stored history are keyed by the pair
(trip, user), so members never read or write each other's conversation. Trip-scoped data (long-term memory)
stays keyed by the trip.
"""

import uuid
from types import SimpleNamespace

import pytest

import src.core.error_handlers as error_handlers
from src.core.session import chat_run_config, chat_thread_id, stream_channel, stream_channel_for

TRIP = str(uuid.uuid4())
ALICE = str(uuid.uuid4())
BOB = str(uuid.uuid4())


def test_two_members_of_one_trip_get_different_threads_and_channels():
    assert chat_thread_id(TRIP, ALICE) != chat_thread_id(TRIP, BOB)
    assert stream_channel(TRIP, ALICE) != stream_channel(TRIP, BOB)
    assert chat_run_config(TRIP, ALICE) == {
        "thread_id": f"{TRIP}:{ALICE}", "trip_id": TRIP, "user_id": ALICE}


def test_progress_is_published_to_the_persons_channel_even_after_the_thread_id_was_reset():
    config = {"configurable": chat_run_config(TRIP, ALICE)}
    config["configurable"]["thread_id"] = f"{TRIP}:{ALICE}-reset-ab12cd34"  # what the worker does after a crash

    assert stream_channel_for(config) == f"stream:{TRIP}:{ALICE}"
    # Callers that only know a thread id keep working
    assert stream_channel_for({"configurable": {"thread_id": "t1"}}) == "stream:t1"


async def test_nodes_publish_to_the_persons_channel_not_the_trips(monkeypatch: pytest.MonkeyPatch):
    import src.agent.nodes.router as router

    published: list[str] = []

    async def _publish(channel: str, _text: str):
        published.append(channel)

    monkeypatch.setattr(router, "publish_thought", _publish)

    # An empty conversation makes the router return right after announcing itself
    result = await router.semantic_router({"messages": []}, {"configurable": chat_run_config(TRIP, ALICE)})

    assert result == {"intent": "TRAVEL_PLANNING"}
    assert published == [f"stream:{TRIP}:{ALICE}"]


async def test_history_is_appended_only_to_the_callers_own_row(monkeypatch: pytest.MonkeyPatch):
    statements: list[tuple[str, dict]] = []

    class _Result:
        def scalars(self):
            return SimpleNamespace(first=lambda: uuid.uuid4())

    class _Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *exc):
            return False

        async def execute(self, statement, params=None):
            statements.append((str(statement), params))
            return _Result()

        async def commit(self):
            return None

    monkeypatch.setattr(error_handlers, "AsyncSessionLocal", lambda: _Session())

    await error_handlers._atomic_db_append(TRIP, ALICE, [{"role": "user", "content": "hi"}])

    sql, params = statements[0]
    assert "user_id = :user_id" in sql
    assert params["user_id"] == uuid.UUID(ALICE)
    assert params["trip_id"] == uuid.UUID(TRIP)


async def test_long_term_memory_stays_scoped_to_the_trip_not_the_persons_chat_thread(monkeypatch: pytest.MonkeyPatch):
    from langchain_core.messages import HumanMessage

    import src.agent.nodes.rag_injector as rag_injector

    seen: dict = {}

    def _search(_vector, **kwargs):
        seen.update(kwargs)
        return []

    async def _publish(*_a, **_kw):
        return None

    monkeypatch.setattr(rag_injector, "embed_text", lambda _text: [0.1] * 384)
    monkeypatch.setattr(rag_injector, "search_memories", _search)
    monkeypatch.setattr(rag_injector, "publish_thought", _publish)

    await rag_injector.inject_memories(
        {"messages": [HumanMessage(content="Plan Kyoto")]}, {"configurable": chat_run_config(TRIP, ALICE)})

    assert seen["trip_id"] == TRIP  # not "<trip>:<user>"
    assert seen["user_id"] == ALICE
