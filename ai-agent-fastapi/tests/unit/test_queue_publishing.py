"""
Publisher confirms: the API answers 202 only once RabbitMQ has confirmed it holds the job. When the broker is
down, unreachable or refuses the message, the caller gets 503 with Retry-After instead of a 202 for a job that
does not exist (which used to leave the chat spinner turning forever).
"""

import socket
import uuid

import pytest
from amqp.exceptions import MessageNacked
from fastapi import FastAPI
from fastapi.testclient import TestClient
from kombu.exceptions import OperationalError

import src.api.chat_routes as chat_routes
from src.exceptions.infrastructure import QueueUnavailableError
from src.workers.publish import PUBLISH_CONFIRM_TIMEOUT_SECONDS, PUBLISH_RETRY_POLICY, enqueue
from src.workers.setup import celery_app
from tests.conftest import RecordingTask

BROKER_FAILURES = [
    OperationalError("[Errno 111] Connection refused"),  # broker down, after kombu's reconnect attempts
    MessageNacked(),  # broker refused the message, e.g. its disk is full
    socket.timeout("timed out waiting for the confirm"),  # no ack within the confirm timeout
    ConnectionResetError("connection reset by peer"),  # connection dropped mid-publish
]


def test_every_publish_waits_for_the_brokers_confirmation():
    assert celery_app.conf.broker_transport_options["confirm_publish"] is True


async def test_enqueue_publishes_with_a_confirm_timeout_and_a_short_reconnect_budget():
    task = RecordingTask(name="process_chat_message")

    job_id = await enqueue(task, trip_id="t1", message="hi")

    assert job_id == "job-1"
    assert task.queued == [{"trip_id": "t1", "message": "hi"}]
    assert task.publish_options == [{
        "retry": True,
        "retry_policy": PUBLISH_RETRY_POLICY,
        "confirm_timeout": PUBLISH_CONFIRM_TIMEOUT_SECONDS,
    }]


@pytest.mark.parametrize("failure", BROKER_FAILURES, ids=lambda e: type(e).__name__)
async def test_enqueue_turns_every_broker_failure_into_queue_unavailable(failure: Exception):
    with pytest.raises(QueueUnavailableError):
        await enqueue(RecordingTask(error=failure), trip_id="t1")


async def test_enqueue_lets_programming_errors_through_as_they_are():
    # A bug (bad arguments, unserialisable data) must stay a loud 500, not be disguised as "broker busy"
    with pytest.raises(TypeError):
        await enqueue(RecordingTask(error=TypeError("Object of type set is not JSON serializable")))


def _client(monkeypatch: pytest.MonkeyPatch, task: RecordingTask) -> TestClient:
    async def _allowed(_trip_id: str, _user_id: str) -> None:
        return None

    monkeypatch.setattr(chat_routes, "verify_ai_access", _allowed)
    monkeypatch.setattr(chat_routes, "process_chat_message", task)
    app = FastAPI()
    app.include_router(chat_routes.router, prefix="/ai")
    return TestClient(app)


@pytest.mark.parametrize("failure", BROKER_FAILURES, ids=lambda e: type(e).__name__)
def test_chat_answers_503_with_retry_after_when_rabbitmq_does_not_confirm(
    monkeypatch: pytest.MonkeyPatch, failure: Exception
):
    client = _client(monkeypatch, RecordingTask(error=failure))

    res = client.post(
        "/ai/chat", json={"trip_id": str(uuid.uuid4()), "message": "hi"}, headers={"X-User-Id": str(uuid.uuid4())}
    )

    assert res.status_code == 503
    assert res.headers["Retry-After"] == str(chat_routes.QUEUE_RETRY_AFTER_SECONDS)


def test_chat_answers_202_only_after_the_job_is_confirmed(monkeypatch: pytest.MonkeyPatch):
    task = RecordingTask()
    client = _client(monkeypatch, task)

    res = client.post(
        "/ai/chat", json={"trip_id": str(uuid.uuid4()), "message": "hi"}, headers={"X-User-Id": str(uuid.uuid4())}
    )

    assert res.status_code == 202
    assert len(task.queued) == 1


def test_a_job_published_from_another_thread_uses_this_app_and_its_broker():
    # enqueue() publishes from a worker thread. Celery's current app is per thread, so without
    # set_default() the task resolved there to Celery's built-in app and tried amqp://guest@localhost.
    import threading

    from src.workers.itinerary_tasks import process_chat_message

    seen: list = []
    thread = threading.Thread(target=lambda: seen.append(process_chat_message.app))
    thread.start()
    thread.join()

    assert seen == [celery_app]
