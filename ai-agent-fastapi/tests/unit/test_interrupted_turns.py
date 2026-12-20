"""
A chat turn whose worker process dies goes back to the queue instead of being lost, and its redelivery closes
the turn out instead of replaying it: the browser gets an answer and ``done`` either way, nothing it already
received is applied twice, and a job that kills its worker every time is parked by RabbitMQ, not looped.
"""

import json
import uuid
from types import SimpleNamespace

import pytest

import src.core.error_handlers as error_handlers
import src.core.telemetry as telemetry
import src.workers.itinerary_tasks as itinerary_tasks
from src.core.error_handlers import INTERRUPTED_TURN_REPLY, celery_agent_boundary, close_out_interrupted_turn
from src.core.session import chat_thread_id
from src.workers.setup import (
    CHAT_DELIVERY_LIMIT,
    CHAT_QUEUE,
    DEAD_LETTER_EXCHANGE,
    PARKING_QUEUES,
    celery_app,
)

TRIP = "11111111-1111-1111-1111-111111111111"
USER = "22222222-2222-2222-2222-222222222222"
RUN = "33333333-3333-3333-3333-333333333333"


# ---------------------------------------------------------------------------
# Queue setup
# ---------------------------------------------------------------------------


def test_chat_turns_run_on_a_quorum_queue_that_parks_a_job_after_too_many_redeliveries():
    route = celery_app.amqp.router.route({}, "process_chat_message")["queue"]

    assert route.name == CHAT_QUEUE.name == "chat"
    assert route.exchange.type == "topic"  # what Celery's delayed delivery on quorum queues routes through
    assert route.queue_arguments == {
        "x-queue-type": "quorum",
        "x-delivery-limit": CHAT_DELIVERY_LIMIT,
        "x-dead-letter-exchange": DEAD_LETTER_EXCHANGE.name,
        "x-dead-letter-routing-key": "chat",
    }


def test_the_parking_queue_receives_what_chat_gives_up_on_and_no_worker_consumes_it():
    parked = PARKING_QUEUES[0]

    assert parked.name == "chat.dead-letter"
    assert parked.exchange.name == DEAD_LETTER_EXCHANGE.name
    assert parked.routing_key == "chat"
    assert parked.queue_arguments["x-queue-type"] == "quorum"
    # A worker consumes every queue in task_queues: listing it there would run a parked turn again
    assert parked.name not in {queue.name for queue in celery_app.conf.task_queues}


def test_a_turn_goes_back_to_the_queue_when_its_worker_dies():
    task = celery_app.tasks["process_chat_message"]

    assert task.reject_on_worker_lost is True
    assert task.acks_late is True


def _delivered_chat_job():
    """
    A chat job as the worker's parent process holds it, with what it tells RabbitMQ recorded: "ack" removes
    the message, ("reject", True) puts it back on the queue, ("reject", False) dead-letters it to parking.
    """
    from celery.contrib.testing.mocks import TaskMessage
    from celery.worker.request import Request

    replies = []
    message = TaskMessage("process_chat_message", kwargs={"trip_id": TRIP, "message": "hi", "user_id": USER,
                                                         "correlation_id": "c1"})
    request = Request(
        message,
        app=celery_app,
        task=celery_app.tasks["process_chat_message"],
        on_ack=lambda *_: replies.append("ack"),
        on_reject=lambda _logger, _errors, requeue: replies.append(("reject", requeue)),
    )
    return request, replies


def _exception_info(exc):
    from billiard.einfo import ExceptionInfo

    try:
        raise exc
    except type(exc):
        return ExceptionInfo()


def test_a_turn_that_hits_the_hard_time_limit_goes_back_to_the_queue_to_be_closed_out():
    from celery.exceptions import TimeLimitExceeded

    request, replies = _delivered_chat_job()

    # What billiard's pool does when the hard limit passes: fail the job, run the timeout handler, kill the child
    request.on_failure(_exception_info(TimeLimitExceeded(240)))
    request.on_timeout(soft=False, timeout=240)

    # Requeued, never acknowledged: the redelivery finds the run already claimed and closes the turn out
    assert replies == [("reject", True)]


def test_a_turn_whose_worker_dies_goes_back_to_the_queue():
    from celery.exceptions import WorkerLostError

    request, replies = _delivered_chat_job()
    request.on_failure(_exception_info(WorkerLostError("SIGKILL")))

    assert replies == [("reject", True)]


def test_a_chat_job_that_raises_is_parked_instead_of_dropped():
    request, replies = _delivered_chat_job()
    request.on_failure(_exception_info(RuntimeError("Redis is down")))

    # Not requeued (it would likely fail again), not acked and lost: the dead-letter exchange parks it
    assert replies == [("reject", False)]


# ---------------------------------------------------------------------------
# First delivery runs the turn, any later delivery closes it out
# ---------------------------------------------------------------------------


class FakeRedis:
    """Implements SET with NX the way Redis does: only the first caller creates the key."""

    def __init__(self, error: Exception | None = None):
        self.keys: dict[str, tuple[str, int]] = {}
        self.error = error

    async def set(self, key, value, nx=False, ex=None):
        if self.error:
            raise self.error
        if nx and key in self.keys:
            return None
        self.keys[key] = (value, ex)
        return True


@pytest.fixture
def turn_paths(monkeypatch: pytest.MonkeyPatch):
    calls: list[tuple] = []

    async def _run_chat(trip_id, message, user_id, correlation_id, itinerary_draft, run_id=None):
        calls.append(("run", run_id))

    async def _close_out(trip_id, message, user_id, correlation_id, run_id):
        calls.append(("close_out", run_id))

    monkeypatch.setattr(itinerary_tasks, "_run_chat", _run_chat)
    monkeypatch.setattr(itinerary_tasks, "close_out_interrupted_turn", _close_out)
    return calls


def _use_redis(monkeypatch: pytest.MonkeyPatch, redis_client: FakeRedis) -> None:
    async def _get():
        return redis_client

    monkeypatch.setattr(itinerary_tasks, "_get_redis", _get)


async def test_the_first_delivery_runs_the_turn_and_a_redelivery_only_closes_it_out(monkeypatch, turn_paths):
    redis_client = FakeRedis()
    _use_redis(monkeypatch, redis_client)

    await itinerary_tasks._handle_chat_message(RUN, TRIP, "Plan Kyoto", USER, "corr-1", None)
    await itinerary_tasks._handle_chat_message(RUN, TRIP, "Plan Kyoto", USER, "corr-1", None)  # worker died

    assert turn_paths == [("run", RUN), ("close_out", RUN)]
    assert redis_client.keys[f"chat-run:{RUN}"] == ("started", itinerary_tasks.CHAT_RUN_CLAIM_TTL_SECONDS)


async def test_two_different_turns_both_run(monkeypatch, turn_paths):
    _use_redis(monkeypatch, FakeRedis())

    await itinerary_tasks._handle_chat_message("run-a", TRIP, "Plan Kyoto", USER, "corr-1", None)
    await itinerary_tasks._handle_chat_message("run-b", TRIP, "Add tea", USER, "corr-2", None)

    assert turn_paths == [("run", "run-a"), ("run", "run-b")]


async def test_when_redis_cannot_answer_the_turn_still_runs(monkeypatch, turn_paths):
    _use_redis(monkeypatch, FakeRedis(error=ConnectionError("redis is down")))

    await itinerary_tasks._handle_chat_message(RUN, TRIP, "Plan Kyoto", USER, "corr-1", None)

    assert turn_paths == [("run", RUN)]


def test_the_job_id_is_the_run_id_on_every_delivery(monkeypatch: pytest.MonkeyPatch):
    seen: list[str] = []

    async def _handle(run_id, *_args):
        seen.append(run_id)

    monkeypatch.setattr(itinerary_tasks, "_handle_chat_message", _handle)
    kwargs = {"trip_id": TRIP, "message": "hi", "user_id": USER, "correlation_id": "c"}

    # apply() runs the task here, with the given job id, the way a worker runs a delivered message
    itinerary_tasks.process_chat_message.apply(kwargs=kwargs, task_id=RUN)
    itinerary_tasks.process_chat_message.apply(kwargs=kwargs, task_id=RUN)

    assert seen == [RUN, RUN]


# ---------------------------------------------------------------------------
# Closing out an interrupted turn
# ---------------------------------------------------------------------------


class FakeStreamer:
    def __init__(self, pubsub_channel: str):
        self.pubsub_channel = pubsub_channel
        self.sent: list[tuple] = []

    async def stream_token(self, token):
        self.sent.append(("token", token))

    async def finish(self):
        self.sent.append(("done",))


@pytest.fixture
def close_out(monkeypatch: pytest.MonkeyPatch):
    state = SimpleNamespace(streamers=[], saved=[], already_saved=False, probes=[])

    def _streamer(channel):
        streamer = FakeStreamer(channel)
        state.streamers.append(streamer)
        return streamer

    async def _already_saved(trip_id, user_id, run_id):
        state.probes.append((trip_id, user_id, run_id))
        return state.already_saved

    async def _append(trip_id, user_id, delta):
        state.saved.append((trip_id, user_id, delta))

    async def _close_redis():
        return None

    monkeypatch.setattr(error_handlers, "AgentStreamer", _streamer)
    monkeypatch.setattr(error_handlers, "_run_already_saved", _already_saved)
    monkeypatch.setattr(error_handlers, "_atomic_db_append", _append)
    monkeypatch.setattr(telemetry, "close_telemetry_redis", _close_redis)
    return state


async def test_an_interrupted_turn_tells_the_user_saves_both_messages_and_unlocks_the_chat(close_out):
    await close_out_interrupted_turn(TRIP, "Plan Kyoto", USER, "corr-1", RUN)

    (streamer,) = close_out.streamers
    assert streamer.pubsub_channel == f"stream:{chat_thread_id(TRIP, USER)}"
    assert streamer.sent == [("token", INTERRUPTED_TURN_REPLY), ("done",)]
    ((trip_id, user_id, delta),) = close_out.saved
    assert (trip_id, user_id) == (TRIP, USER)
    assert delta[0] == {"id": RUN, "role": "user", "content": "Plan Kyoto"}
    assert (delta[1]["role"], delta[1]["content"]) == ("agent", INTERRUPTED_TURN_REPLY)


async def test_a_turn_that_finished_before_its_worker_died_only_sends_done_again(close_out):
    close_out.already_saved = True

    await close_out_interrupted_turn(TRIP, "Plan Kyoto", USER, "corr-1", RUN)

    assert close_out.probes == [(TRIP, USER, RUN)]
    assert close_out.streamers[0].sent == [("done",)]
    assert close_out.saved == []  # nothing saved twice


async def test_the_chat_is_unlocked_even_when_the_history_cannot_be_read(monkeypatch, close_out):
    async def _db_down(*_args):
        raise ConnectionError("postgres is down")

    monkeypatch.setattr(error_handlers, "_run_already_saved", _db_down)

    await close_out_interrupted_turn(TRIP, "Plan Kyoto", USER, "corr-1", RUN)

    assert close_out.streamers[0].sent == [("done",)]


async def test_the_saved_check_looks_for_the_run_id_in_this_persons_history_on_this_trip(monkeypatch):
    executed: list[tuple[str, dict]] = []

    class _Session:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *_exc):
            return False

        async def execute(self, stmt, params):
            executed.append((str(stmt), params))
            return SimpleNamespace(first=lambda: (1,))

    monkeypatch.setattr(error_handlers, "AsyncSessionLocal", _Session)

    assert await error_handlers._run_already_saved(TRIP, USER, RUN) is True

    ((sql, params),) = executed
    assert "messages @> CAST(:probe AS jsonb)" in sql
    assert params == {"trip_id": uuid.UUID(TRIP), "user_id": uuid.UUID(USER), "probe": json.dumps([{"id": RUN}])}


async def test_a_normal_turn_saves_the_users_message_under_the_run_id(monkeypatch, close_out):
    async def _fallback(*_args):
        return "Sorry."

    monkeypatch.setattr(error_handlers, "_execute_fallback_llm", _fallback)

    @celery_agent_boundary
    async def crashing_turn(*_args):
        raise RuntimeError("boom")

    await crashing_turn(TRIP, "Plan Kyoto", USER, "corr-1", None, run_id=RUN)

    assert close_out.saved[0][2][0] == {"id": RUN, "role": "user", "content": "Plan Kyoto"}
