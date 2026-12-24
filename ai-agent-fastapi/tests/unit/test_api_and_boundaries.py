"""
Component and unit tests for FastAPI chat routes, error boundaries, and atomic DB persistence
(Phase 4 of Task 002).
"""

from types import SimpleNamespace
import uuid
import grpc
import pydantic
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

import src.api.chat_routes as chat_routes
import src.core.database as core_db
from src.core.error_handlers import _atomic_db_append, node_error_boundary, tool_error_boundary
from src.exceptions.agent import GraphStateError
from tests.conftest import RecordingTask


def _allow_all_trip_access(monkeypatch: pytest.MonkeyPatch) -> None:
    async def _ok(_trip_id: str, _user_id: str) -> None:
        return None

    monkeypatch.setattr(chat_routes, "verify_trip_membership", _ok)
    monkeypatch.setattr(chat_routes, "verify_ai_access", _ok)


def _build_test_client() -> TestClient:
    app = FastAPI()
    app.include_router(chat_routes.router, prefix="/ai")
    return TestClient(app)


class _DummyRpcError(grpc.RpcError):
    pass


class _TinyModel(pydantic.BaseModel):
    count: int


def test_chat_endpoint_rejects_missing_or_invalid_user_id_and_forwards_valid_request(
    monkeypatch: pytest.MonkeyPatch,
):
    """Bug #12 Prove-It test: missing or non-UUID X-User-Id must fail fast instead of queueing 'anonymous'."""
    queued: list[dict] = []
    _allow_all_trip_access(monkeypatch)
    monkeypatch.setattr(
        chat_routes,
        "process_chat_message",
        RecordingTask(queued),
    )

    client = _build_test_client()
    payload = {"trip_id": str(uuid.uuid4()), "message": "Add Louvre", "itinerary_draft": {"days": []}}

    res_missing = client.post("/ai/chat", json=payload)
    assert res_missing.status_code in (400, 401)
    assert queued == []

    res_invalid = client.post("/ai/chat", json=payload, headers={"X-User-Id": "not-a-uuid"})
    assert res_invalid.status_code in (400, 401)
    assert queued == []

    valid_user = str(uuid.uuid4())
    res_ok = client.post(
        "/ai/chat",
        json=payload,
        headers={"X-User-Id": valid_user, "X-Correlation-Id": "corr-123"},
    )
    assert res_ok.status_code == 202
    assert len(queued) == 1
    assert queued[0]["user_id"] == valid_user
    assert queued[0]["correlation_id"] == "corr-123"
    assert queued[0]["itinerary_draft"] == {"days": []}


def test_chat_history_normalizes_legacy_roles_and_validates_trip_uuid(monkeypatch: pytest.MonkeyPatch):
    client = _build_test_client()
    _allow_all_trip_access(monkeypatch)
    headers = {"X-User-Id": str(uuid.uuid4())}

    res_bad = client.get("/ai/chat/not-a-uuid/history", headers=headers)
    assert res_bad.status_code == 400

    class _ScalarResult:
        def __init__(self, row):
            self._row = row

        def scalars(self):
            return SimpleNamespace(first=lambda: self._row)

    class _FakeSession:
        def __init__(self, row):
            self._row = row

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return False

        async def execute(self, _stmt):
            return _ScalarResult(self._row)

    trip_id = str(uuid.uuid4())

    # Empty history record -> {"messages": []}
    monkeypatch.setattr(core_db, "AsyncSessionLocal", lambda: _FakeSession(None))
    assert client.get(f"/ai/chat/{trip_id}/history", headers=headers).json() == {"messages": []}

    # Mixed legacy "type": "human"/"ai" and current "role": "user"/"agent", dropping blanks
    row = SimpleNamespace(
        messages=[
            {"id": "m1", "type": "human", "content": "Hi"},
            {"id": "m2", "type": "ai", "content": "Hello!"},
            {"id": "m3", "role": "user", "content": "Empty ignored:"},
            {"id": "m4", "role": "agent", "content": ""},
        ]
    )
    monkeypatch.setattr(core_db, "AsyncSessionLocal", lambda: _FakeSession(row))
    body = client.get(f"/ai/chat/{trip_id}/history", headers=headers).json()
    assert body["messages"] == [
        {"id": "m1", "role": "user", "content": "Hi"},
        {"id": "m2", "role": "agent", "content": "Hello!"},
        {"id": "m3", "role": "user", "content": "Empty ignored:"},
    ]


def test_stream_chat_forwards_redis_chunks_until_done(monkeypatch: pytest.MonkeyPatch):
    events = [
        {"data": b'{"type":"token","content":"Hi"}'},
        {"data": b'{"type":"done"}'},
    ]
    state = {"unsubscribed": False, "closed": False}

    class _FakePubSub:
        async def subscribe(self, _channel: str):
            return None

        async def get_message(self, **_kwargs):
            return events.pop(0) if events else None

        async def unsubscribe(self, _channel: str):
            state["unsubscribed"] = True

    class _FakeRedis:
        def pubsub(self):
            return _FakePubSub()

        async def close(self):
            state["closed"] = True

    subscribed: list[str] = []
    original_subscribe = _FakePubSub.subscribe

    async def _recording_subscribe(self, channel: str):
        subscribed.append(channel)
        return await original_subscribe(self, channel)

    monkeypatch.setattr(_FakePubSub, "subscribe", _recording_subscribe)
    monkeypatch.setattr(chat_routes.redis, "from_url", lambda _url: _FakeRedis())
    _allow_all_trip_access(monkeypatch)
    client = _build_test_client()
    user_id = str(uuid.uuid4())

    res = client.get("/ai/chat/trip-1/stream", headers={"X-User-Id": user_id})
    assert res.status_code == 200
    # The channel is the caller's own: one chat per person per trip
    assert subscribed == [f"stream:trip-1:{user_id}"]
    assert "text/event-stream" in res.headers["content-type"]
    assert '"content":"Hi"' in res.text
    assert '"type":"done"' in res.text
    assert state["unsubscribed"] is True
    assert state["closed"] is True


def test_stream_chat_times_out_and_cleans_up_pubsub(monkeypatch: pytest.MonkeyPatch):
    state = {"unsubscribed": False, "closed": False}

    class _IdlePubSub:
        async def subscribe(self, _channel: str):
            return None

        async def get_message(self, **_kwargs):
            return None

        async def unsubscribe(self, _channel: str):
            state["unsubscribed"] = True

    class _IdleRedis:
        def pubsub(self):
            return _IdlePubSub()

        async def close(self):
            state["closed"] = True

    # Set timeout to 0 instead of monkeypatching global time.monotonic (which asyncio/anyio rely on).
    monkeypatch.setattr(chat_routes, "SSE_TIMEOUT", 0)
    monkeypatch.setattr(chat_routes.redis, "from_url", lambda _url: _IdleRedis())
    _allow_all_trip_access(monkeypatch)

    client = _build_test_client()
    res = client.get("/ai/chat/trip-timeout/stream", headers={"X-User-Id": str(uuid.uuid4())})

    assert res.status_code == 200
    assert "Stream timed out." in res.text
    assert state["unsubscribed"] is True
    assert state["closed"] is True


async def test_tool_and_node_error_boundaries():
    @tool_error_boundary
    def sync_ok(x: int) -> int:
        return x + 1

    @tool_error_boundary
    def sync_val_err():
        _TinyModel(count="bad")

    @tool_error_boundary
    def sync_rpc_err():
        raise _DummyRpcError("unavailable")

    @tool_error_boundary
    def sync_unknown():
        raise RuntimeError("boom")

    @tool_error_boundary
    async def async_val_err():
        _TinyModel(count="bad")

    @tool_error_boundary
    async def async_rpc_err():
        raise ConnectionError("lost")

    @tool_error_boundary
    async def async_unknown():
        raise ValueError("oops")

    assert sync_ok(2) == 3
    assert sync_val_err().startswith("[System] Validation Error in sync_val_err")
    assert sync_rpc_err().startswith("[System] Fatal API Error in sync_rpc_err")
    assert sync_unknown() == "Error executing sync_unknown: boom"
    assert (await async_val_err()).startswith("[System] Validation Error in async_val_err")
    assert (await async_rpc_err()).startswith("[System] Fatal API Error in async_rpc_err")
    assert await async_unknown() == "Error executing async_unknown: oops"

    @node_error_boundary
    def sync_bad_node():
        raise KeyError("missing")

    @node_error_boundary
    async def async_bad_node():
        raise RuntimeError("crash")

    with pytest.raises(GraphStateError):
        sync_bad_node()
    with pytest.raises(GraphStateError):
        await async_bad_node()


async def test_atomic_db_append_updates_or_inserts_chat_history(monkeypatch: pytest.MonkeyPatch):
    import src.core.error_handlers as error_handlers

    executed_sql: list[str] = []
    committed = {"count": 0}

    class _FakeExecResult:
        def __init__(self, first_val):
            self._first_val = first_val

        def scalars(self):
            return SimpleNamespace(first=lambda: self._first_val)

    class _FakeDbSession:
        def __init__(self, update_returns):
            self._update_returns = update_returns

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return False

        async def execute(self, stmt, _params):
            sql = str(stmt)
            executed_sql.append(sql)
            if sql.startswith("UPDATE"):
                return _FakeExecResult(self._update_returns)
            return _FakeExecResult(None)

        async def commit(self):
            committed["count"] += 1

    trip_id = str(uuid.uuid4())
    user_id = str(uuid.uuid4())

    # 1. Existing row: only UPDATE + commit (no INSERT)
    monkeypatch.setattr(error_handlers, "AsyncSessionLocal", lambda: _FakeDbSession(trip_id))
    await _atomic_db_append(trip_id, user_id, [{"role": "user", "content": "hi"}])
    assert len(executed_sql) == 1
    assert executed_sql[0].startswith("UPDATE chat_history")
    assert committed["count"] == 1

    # 2. Missing row: UPDATE returns None -> falls back to INSERT + commit
    executed_sql.clear()
    monkeypatch.setattr(error_handlers, "AsyncSessionLocal", lambda: _FakeDbSession(None))
    await _atomic_db_append(trip_id, user_id, [{"role": "user", "content": "hi"}])
    assert len(executed_sql) == 2
    assert executed_sql[0].startswith("UPDATE chat_history")
    assert executed_sql[1].startswith("INSERT INTO chat_history")
    assert committed["count"] == 2
