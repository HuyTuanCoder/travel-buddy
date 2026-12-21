import os
from celery import Celery
from celery.signals import worker_init
from kombu import Exchange, Queue
from src.core.telemetry import setup_telemetry
from src.core.config import settings

setup_telemetry()

RABBITMQ_URL = settings.RABBITMQ_URL

# ---------------------------------------------------------------------------------------------------------
# Queues
#
# Chat turns and memory extraction each have their own queue and their own worker (docker-compose.yml), so a
# burst of memory jobs waits in its own line and never delays a chat reply.
#
# Both are quorum queues, because only quorum queues count how often a message was delivered.
# When a worker process dies mid-job, the job goes back to the queue (reject_on_worker_lost on the task); the
# count is what stops a job that kills its worker every time from looping forever: past the limit, RabbitMQ
# moves it to a parking queue through the dead-letter exchange instead of delivering it again.
#
# A queue's type cannot change once it exists (RabbitMQ refuses to redeclare it with other arguments), so
# the jobs moved to new queues instead of converting Celery's default "celery" queue in place.
# ---------------------------------------------------------------------------------------------------------
DEAD_LETTER_EXCHANGE = Exchange("ai.dead-letter", type="direct")

# Times a chat turn may be handed back to the queue before RabbitMQ parks it: the first delivery runs the
# turn, a redelivery only closes it out (itinerary_tasks.py), and one more redelivery covers the close-out
# itself dying. A third return means something kills the worker before our code runs, so it is parked.
CHAT_DELIVERY_LIMIT = 2

# Memory extraction is safe to run again (facts are upserted under ids derived from their topic), so a
# redelivery simply reruns it; the limit only stops a job that kills its worker every time.
MEMORY_DELIVERY_LIMIT = 2

# How long a parked message is kept for someone to inspect it before RabbitMQ deletes it.
PARKED_MESSAGE_TTL_MS = 7 * 24 * 60 * 60 * 1000


def work_queue(name: str, delivery_limit: int) -> Queue:
    """A durable quorum queue that parks a message on <name>.dead-letter after too many redeliveries."""
    return Queue(
        name,
        # A topic exchange, because Celery's native delayed delivery (how ETA and countdown work on quorum
        # queues) only routes through topic exchanges. A plain routing key like "chat" matches exactly.
        Exchange(name, type="topic"),
        routing_key=name,
        queue_arguments={
            "x-queue-type": "quorum",
            "x-delivery-limit": delivery_limit,
            "x-dead-letter-exchange": DEAD_LETTER_EXCHANGE.name,
            "x-dead-letter-routing-key": name,
        },
    )


def parking_queue(name: str) -> Queue:
    """Where RabbitMQ moves the messages <name> gave up on. Nothing consumes it: people inspect it."""
    return Queue(
        f"{name}.dead-letter",
        DEAD_LETTER_EXCHANGE,
        routing_key=name,
        queue_arguments={"x-queue-type": "quorum", "x-message-ttl": PARKED_MESSAGE_TTL_MS},
    )


CHAT_QUEUE = work_queue("chat", CHAT_DELIVERY_LIMIT)
MEMORY_QUEUE = work_queue("memory", MEMORY_DELIVERY_LIMIT)
# Kept out of task_queues on purpose: a worker consumes every queue listed there, and would run a parked
# job again. They are declared once at worker start instead.
PARKING_QUEUES = (parking_queue(CHAT_QUEUE.name), parking_queue(MEMORY_QUEUE.name))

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
    # Eight jobs at once per worker (the memory worker overrides this with --concurrency 2 in
    # docker-compose.yml); each child process runs one job. Set on purpose because the default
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
    task_queues=(CHAT_QUEUE, MEMORY_QUEUE),
    task_routes={
        "process_chat_message": {"queue": CHAT_QUEUE.name},
        "process_evicted_memory": {"queue": MEMORY_QUEUE.name},
    },
    # A task added later without a route lands with the background work, never in front of chat turns
    task_default_queue=MEMORY_QUEUE.name,
)


@worker_init.connect
def declare_queues(**_kwargs) -> None:
    """
    Idempotently declares the dead-letter exchange, parking queues, and all work queues before the worker's
    Consumer bootsteps start.

    Two reasons this runs on every worker instead of letting each worker declare only its own `-Q` queue:
    1. Without the parking queues and dead-letter exchange, messages exceeding `x-delivery-limit` are dropped.
    2. Celery 5.6's `DelayedDelivery` bootstep binds every queue in `app.amqp.queues` (both `chat` and `memory`),
       even when the worker consumes only one with `-Q`. Without pre-declaring both work queues here, whichever
       worker boots first hits a RabbitMQ 404 on the other worker's exchange and disables native delayed delivery.

    Runs in the worker's main process on a short-lived connection closed before any prefork child spawns.
    Declaring a queue does not cause this worker to consume it.
    """
    with celery_app.connection_for_write() as connection:
        connection.ensure_connection(max_retries=5)
        channel = connection.default_channel
        # Parking queues first so the dead-letter exchange exists before work queues can route into it.
        for queue in (*PARKING_QUEUES, *celery_app.conf.task_queues):
            queue.bind(channel).declare()
