"""
Worker hygiene: the limits that keep one bad job, a hung Gemini call or a deploy from taking the
AI worker down with it. The time limits must nest, each shorter than the one outside it:
one Gemini call < the task's soft limit < its hard limit < Docker's shutdown grace period.
"""

from pathlib import Path

import pytest
import yaml

import src.core.config as core_config
from src.workers.setup import celery_app

COMPOSE_FILE = Path(__file__).resolve().parents[3] / "docker-compose.yml"


def _worker_service() -> dict:
    return yaml.safe_load(COMPOSE_FILE.read_text())["services"]["ai-agent-celery"]


def test_each_gemini_call_has_a_timeout_and_a_small_retry_budget(monkeypatch: pytest.MonkeyPatch):
    created: list[dict] = []
    monkeypatch.setattr(core_config, "ChatVertexAI", lambda **kwargs: created.append(kwargs))

    core_config.get_llm()

    assert created[0]["timeout"] == core_config.LLM_CALL_TIMEOUT_SECONDS
    assert created[0]["max_retries"] == core_config.LLM_MAX_RETRIES


def test_time_limits_nest_from_one_call_up_to_a_deploy():
    grace_seconds = int(_worker_service()["stop_grace_period"].removesuffix("s"))

    assert (
        core_config.LLM_CALL_TIMEOUT_SECONDS
        < celery_app.conf.task_soft_time_limit
        < celery_app.conf.task_time_limit
        < grace_seconds
    )


def test_the_worker_runs_a_fixed_number_of_jobs_and_recycles_its_processes():
    conf = celery_app.conf
    assert conf.worker_concurrency == 8
    assert conf.worker_prefetch_multiplier == 1  # a child holds only the job it is running
    assert conf.task_acks_late is True  # a job leaves the queue only after it finished
    assert conf.worker_max_tasks_per_child == 100
    assert conf.worker_max_memory_per_child == 1_000_000


def test_the_worker_container_restarts_and_is_health_checked_through_the_worker_itself():
    service = _worker_service()

    assert service["restart"] == "unless-stopped"
    check = " ".join(service["healthcheck"]["test"])
    assert "inspect ping" in check and "celery@$$HOSTNAME" in check


# ---------------------------------------------------------------------------
# Chat and memory jobs on separate queues and workers
# ---------------------------------------------------------------------------


def _service(name: str) -> dict:
    return yaml.safe_load(COMPOSE_FILE.read_text())["services"][name]


def _consumed_queues(service: dict) -> list[str]:
    command = service["command"]
    return command[command.index("-Q") + 1].split(",")


def test_memory_jobs_have_their_own_quorum_queue_that_parks_after_too_many_redeliveries():
    from src.workers.setup import DEAD_LETTER_EXCHANGE, MEMORY_DELIVERY_LIMIT, PARKING_QUEUES

    route = celery_app.amqp.router.route({}, "process_evicted_memory")["queue"]

    assert route.name == "memory"
    assert route.queue_arguments == {
        "x-queue-type": "quorum",
        "x-delivery-limit": MEMORY_DELIVERY_LIMIT,
        "x-dead-letter-exchange": DEAD_LETTER_EXCHANGE.name,
        "x-dead-letter-routing-key": "memory",
    }
    assert "memory.dead-letter" in [queue.name for queue in PARKING_QUEUES]
    assert celery_app.tasks["process_evicted_memory"].reject_on_worker_lost is True


def test_every_task_is_routed_and_unrouted_work_never_lands_in_front_of_chat_turns():
    our_tasks = [name for name in celery_app.tasks if not name.startswith("celery.")]

    assert sorted(our_tasks) == ["process_chat_message", "process_evicted_memory"]
    assert {name: celery_app.amqp.router.route({}, name)["queue"].name for name in our_tasks} == {
        "process_chat_message": "chat",
        "process_evicted_memory": "memory",
    }
    assert celery_app.conf.task_default_queue == "memory"
    # The old default queue is gone from the app: nothing publishes to it or consumes it any more
    assert [queue.name for queue in celery_app.conf.task_queues] == ["chat", "memory"]


def test_the_chat_worker_and_the_memory_worker_each_consume_only_their_own_queue():
    chat, memory = _service("ai-agent-celery"), _service("ai-agent-celery-memory")

    assert _consumed_queues(chat) == ["chat"]
    assert _consumed_queues(memory) == ["memory"]
    assert memory["command"][memory["command"].index("--concurrency") + 1] == "2"


def test_both_workers_get_the_same_restart_health_check_and_shutdown_grace():
    chat, memory = _service("ai-agent-celery"), _service("ai-agent-celery-memory")

    for key in ("image", "restart", "stop_grace_period", "healthcheck", "environment", "depends_on"):
        assert chat[key] == memory[key], key
    assert chat["container_name"] != memory["container_name"]


def test_queued_jobs_survive_a_recreated_broker():
    compose = yaml.safe_load(COMPOSE_FILE.read_text())
    broker = compose["services"]["rabbitmq"]

    # RabbitMQ stores its data under a folder named after the host: both are needed
    assert broker["hostname"] == "rabbitmq"
    assert "rabbitmq-data:/var/lib/rabbitmq" in broker["volumes"]
    assert "rabbitmq-data" in compose["volumes"]


def test_worker_init_declares_parking_and_all_work_queues(monkeypatch: pytest.MonkeyPatch):
    """
    Guards against Celery's DelayedDelivery startup race: whichever worker starts first must
    pre-declare both work queues and both parking queues before Consumer bootsteps bind them.
    """
    import src.workers.setup as worker_setup

    declared: list[str] = []

    class _FakeBoundQueue:
        def __init__(self, name: str):
            self.name = name

        def declare(self):
            declared.append(self.name)

    class _FakeConnection:
        default_channel = object()

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def ensure_connection(self, max_retries: int):
            assert max_retries == 5

    monkeypatch.setattr(worker_setup.celery_app, "connection_for_write", lambda: _FakeConnection())
    for queue in (*worker_setup.PARKING_QUEUES, *worker_setup.celery_app.conf.task_queues):
        monkeypatch.setattr(queue, "bind", lambda _channel, q=queue: _FakeBoundQueue(q.name))

    worker_setup.declare_queues()

    assert declared == ["chat.dead-letter", "memory.dead-letter", "chat", "memory"]
