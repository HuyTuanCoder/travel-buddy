"""
Bug #20 regression tests: every trip-scoped AI endpoint must verify trip membership with
itinerary-service before reading or writing anything for ``trip_id``.
"""

import sys
import types
import uuid
from contextlib import asynccontextmanager
from types import SimpleNamespace

import grpc
import pytest
from fastapi import FastAPI, HTTPException
from fastapi.testclient import TestClient

import src.api.chat_routes as chat_routes
import src.core.database as core_db
import src.core.trip_access as trip_access
from src.generated import itinerary_pb2, itinerary_pb2_grpc

MEMBER = str(uuid.uuid4())      # owner or editor: may use the AI
VIEWER = str(uuid.uuid4())      # member, but may not use the AI
INTRUDER = str(uuid.uuid4())
TRIP = str(uuid.uuid4())


def _client() -> TestClient:
    app = FastAPI()
    app.include_router(chat_routes.router, prefix="/ai")
    return TestClient(app)


@pytest.fixture
def members_only(monkeypatch: pytest.MonkeyPatch) -> list[tuple[str, str]]:
    """Fake itinerary-service verdicts: only MEMBER belongs to TRIP. Records every check performed."""
    checks: list[tuple[str, str]] = []

    async def _verify_ai(trip_id: str, user_id: str) -> None:
        checks.append((trip_id, user_id))
        if (trip_id, user_id) != (TRIP, MEMBER):
            raise HTTPException(status_code=403, detail="Only owners and editors can use the AI assistant on this trip.")

    async def _verify_member(trip_id: str, user_id: str) -> None:
        checks.append((trip_id, user_id))
        if trip_id != TRIP or user_id not in (MEMBER, VIEWER):
            raise HTTPException(status_code=403, detail="You are not a member of this trip.")

    monkeypatch.setattr(chat_routes, "verify_trip_membership", _verify_member)
    monkeypatch.setattr(chat_routes, "verify_ai_access", _verify_ai)
    return checks


def test_chat_denies_non_member_and_never_queues_a_task(monkeypatch: pytest.MonkeyPatch, members_only):
    queued: list[dict] = []
    monkeypatch.setattr(chat_routes, "process_chat_message", SimpleNamespace(delay=lambda **kw: queued.append(kw)))
    payload = {"trip_id": TRIP, "message": "hi"}

    assert _client().post("/ai/chat", json=payload, headers={"X-User-Id": INTRUDER}).status_code == 403
    assert queued == []
    assert _client().post("/ai/chat", json=payload, headers={"X-User-Id": MEMBER}).status_code == 202
    assert len(queued) == 1


def test_history_denies_non_member_before_touching_the_database(monkeypatch: pytest.MonkeyPatch, members_only):
    def _must_not_open_session():
        raise AssertionError("DB must not be read for a non-member")

    monkeypatch.setattr(core_db, "AsyncSessionLocal", _must_not_open_session)

    assert _client().get(f"/ai/chat/{TRIP}/history", headers={"X-User-Id": INTRUDER}).status_code == 403
    assert _client().get(f"/ai/chat/{TRIP}/history").status_code == 401  # no identity at all


def test_finalize_denies_non_member_and_never_queues_extraction(monkeypatch: pytest.MonkeyPatch, members_only):
    queued: list[tuple] = []

    @asynccontextmanager
    async def _from_conn_string(_conn: str):
        raise AssertionError("checkpoint must not be read for a non-member")
        yield  # pragma: no cover

    fake_module = types.ModuleType("langgraph.checkpoint.postgres.aio")
    fake_module.AsyncPostgresSaver = SimpleNamespace(from_conn_string=_from_conn_string)  # libpq may be absent
    monkeypatch.setitem(sys.modules, "langgraph.checkpoint.postgres.aio", fake_module)

    import src.workers.memory_tasks as memory_tasks

    monkeypatch.setattr(memory_tasks, "process_evicted_memory", SimpleNamespace(delay=lambda *a, **kw: queued.append(a)))

    res = _client().post("/ai/chat/finalize", json={"trip_id": TRIP}, headers={"X-User-Id": INTRUDER})
    assert res.status_code == 403
    assert queued == []


class _FakeItineraryService(itinerary_pb2_grpc.ItineraryGrpcServiceServicer):
    """Real gRPC server on a local port answering VerifyTripMembership like itinerary-service does."""

    async def VerifyTripMembership(self, request, context):
        if request.trip_id == "not-a-uuid":
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "bad uuid")
        if (request.trip_id, request.user_id) != (TRIP, MEMBER):
            await context.abort(grpc.StatusCode.PERMISSION_DENIED, "not a member")
        return itinerary_pb2.EmptyGrpcResponse(success=True)


async def test_verify_trip_membership_maps_grpc_status_codes_over_the_wire(monkeypatch: pytest.MonkeyPatch):
    server = grpc.aio.server()
    itinerary_pb2_grpc.add_ItineraryGrpcServiceServicer_to_server(_FakeItineraryService(), server)
    port = server.add_insecure_port("localhost:0")
    await server.start()
    try:
        monkeypatch.setattr(trip_access.settings, "ITINERARY_GRPC_URL", f"localhost:{port}")

        await trip_access.verify_trip_membership(TRIP, MEMBER)  # member: no exception

        with pytest.raises(HTTPException) as denied:
            await trip_access.verify_trip_membership(TRIP, INTRUDER)
        assert denied.value.status_code == 403

        with pytest.raises(HTTPException) as bad:
            await trip_access.verify_trip_membership("not-a-uuid", MEMBER)
        assert bad.value.status_code == 400
    finally:
        await server.stop(None)

    # Server gone: must fail CLOSED with 503, never silently allow.
    monkeypatch.setattr(trip_access.settings, "ITINERARY_GRPC_URL", f"localhost:{port}")
    monkeypatch.setattr(trip_access, "VERIFY_TIMEOUT_SECONDS", 1)
    with pytest.raises(HTTPException) as down:
        await trip_access.verify_trip_membership(TRIP, MEMBER)
    assert down.value.status_code == 503


def test_viewers_may_read_but_not_use_the_ai(monkeypatch: pytest.MonkeyPatch, members_only):
    queued: list[dict] = []
    monkeypatch.setattr(chat_routes, "process_chat_message", SimpleNamespace(delay=lambda **kw: queued.append(kw)))

    res = _client().post("/ai/chat", json={"trip_id": TRIP, "message": "hi"}, headers={"X-User-Id": VIEWER})

    assert res.status_code == 403
    assert queued == []


def test_stream_needs_an_identity_and_membership_and_listens_only_to_the_callers_own_channel(
    monkeypatch: pytest.MonkeyPatch, members_only
):
    subscribed: list[str] = []

    class _FakePubSub:
        async def subscribe(self, channel: str):
            subscribed.append(channel)

        async def get_message(self, **_kwargs):
            return {"data": b'{"type":"done"}'}

        async def unsubscribe(self, _channel: str):
            return None

    class _FakeRedis:
        def pubsub(self):
            return _FakePubSub()

        async def close(self):
            return None

    monkeypatch.setattr(chat_routes.redis, "from_url", lambda _url: _FakeRedis())

    assert _client().get(f"/ai/chat/{TRIP}/stream").status_code == 401  # no identity
    assert _client().get(f"/ai/chat/{TRIP}/stream", headers={"X-User-Id": INTRUDER}).status_code == 403
    assert subscribed == []  # an outsider never reaches Redis

    assert _client().get(f"/ai/chat/{TRIP}/stream", headers={"X-User-Id": MEMBER}).status_code == 200
    assert _client().get(f"/ai/chat/{TRIP}/stream", headers={"X-User-Id": VIEWER}).status_code == 200
    assert subscribed == [f"stream:{TRIP}:{MEMBER}", f"stream:{TRIP}:{VIEWER}"]


class _FakeAiAccessService(itinerary_pb2_grpc.ItineraryGrpcServiceServicer):
    """Answers VerifyAiAccess like itinerary-service: members pass, everyone else is refused."""

    async def VerifyAiAccess(self, request, context):
        if request.trip_id == "not-a-uuid":
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "bad uuid")
        if (request.trip_id, request.user_id) != (TRIP, MEMBER):
            await context.abort(grpc.StatusCode.PERMISSION_DENIED, "viewers cannot use the AI")
        return itinerary_pb2.EmptyGrpcResponse(success=True)


async def test_verify_ai_access_maps_grpc_status_codes_over_the_wire(monkeypatch: pytest.MonkeyPatch):
    server = grpc.aio.server()
    itinerary_pb2_grpc.add_ItineraryGrpcServiceServicer_to_server(_FakeAiAccessService(), server)
    port = server.add_insecure_port("localhost:0")
    await server.start()
    try:
        monkeypatch.setattr(trip_access.settings, "ITINERARY_GRPC_URL", f"localhost:{port}")

        await trip_access.verify_ai_access(TRIP, MEMBER)

        with pytest.raises(HTTPException) as denied:
            await trip_access.verify_ai_access(TRIP, VIEWER)
        assert denied.value.status_code == 403
        assert "owners and editors" in denied.value.detail

        with pytest.raises(HTTPException) as bad:
            await trip_access.verify_ai_access("not-a-uuid", MEMBER)
        assert bad.value.status_code == 400
    finally:
        await server.stop(None)

    monkeypatch.setattr(trip_access, "VERIFY_TIMEOUT_SECONDS", 1)
    with pytest.raises(HTTPException) as down:
        await trip_access.verify_ai_access(TRIP, MEMBER)
    assert down.value.status_code == 503
