import os
from celery import Celery
from src.core.telemetry import setup_telemetry
from src.core.config import settings

setup_telemetry()

RABBITMQ_URL = settings.RABBITMQ_URL

celery_app = Celery(
    "travel_buddy_ai",
    broker=RABBITMQ_URL,
    include=["src.workers.itinerary_tasks", "src.workers.memory_tasks"]
)
# Celery's "current app" is per thread: a new Celery() becomes current only in the thread that created it.
# The tasks are declared with @shared_task, which looks the app up when used, so a job published from another
# thread (publish.py does that, to wait for the broker's ack off the event loop) would find Celery's built-in
# default app instead and try amqp://guest@localhost. Making this app the default for every thread fixes that.
celery_app.set_default()

celery_app.conf.update(
    task_acks_late=True,
    worker_prefetch_multiplier=1,
    # Task timeouts: soft limit raises SoftTimeLimitExceeded, hard limit kills the worker.
    # Nested: one Gemini call (LLM_CALL_TIMEOUT_SECONDS) < soft limit < hard limit < docker stop_grace_period.
    task_soft_time_limit=180,
    task_time_limit=240,
    # Eight jobs at once per worker; each child process runs one job. Set on purpose because the default
    # is one child per CPU, which changes with the machine, and a turn mostly waits on Gemini, not the CPU.
    # Measured in the Linux image: the parent loads ~710 MB of libraries once and the children share it
    # (fork, copy-on-write); each child adds ~60-130 MB of its own, so 8 children add roughly 1 GB.
    worker_concurrency=8,
    # Replace a child process after 100 jobs, or after the job that takes it past ~1 GB of resident memory
    # (shared pages included: a fresh child already shows ~750 MB), so a slow leak cannot build up.
    worker_max_tasks_per_child=100,
    worker_max_memory_per_child=1_000_000,  # KiB
    # Publisher confirms: a publish waits until RabbitMQ says it stored the message (or refused it), so
    # "the API answered 202" means "the job is in the queue", not "the job left this process" (see publish.py).
    broker_transport_options={"confirm_publish": True},
    # Broker connection retry on startup
    broker_connection_retry_on_startup=True,
)
