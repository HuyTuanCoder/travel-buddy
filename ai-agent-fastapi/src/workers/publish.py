"""
Handing a job to RabbitMQ, and knowing that it arrived.

With publisher confirms switched on (``confirm_publish`` in ``setup.py``), every publish waits until the broker
answers: an ack means the message is stored in the queue, a nack means the broker refused it. Without confirms a
publish only means "the bytes left this process", so a broker restart could swallow a chat turn while the API
still answered 202 and the browser waited for a reply that would never come.
"""

import asyncio

import structlog
from amqp.exceptions import ChannelError, MessageNacked
from celery import Task
from kombu.exceptions import OperationalError

from src.exceptions.infrastructure import QueueUnavailableError

logger = structlog.get_logger(__name__)

# How long to wait for the broker's ack before giving up on one publish.
PUBLISH_CONFIRM_TIMEOUT_SECONDS = 5

# Reconnect attempts when the connection to RabbitMQ is broken: the first retry at once, then half a second
# apart. Each attempt can also wait up to broker_connection_timeout to connect, so a broker that is down
# turns into an error within seconds instead of hanging the request.
PUBLISH_RETRY_POLICY = {"max_retries": 2, "interval_start": 0, "interval_step": 0.5, "interval_max": 1}

# Everything that means "the broker does not have the message": the connection could not be made or broke
# (kombu wraps that as OperationalError, a raw socket error is an OSError, which includes timeouts), the
# broker refused the message (nack), or it closed the channel.
_BROKER_ERRORS = (OperationalError, MessageNacked, ChannelError, OSError)


async def enqueue(task: Task, **kwargs) -> str:
    """
    Publishes one job and returns its id once RabbitMQ has confirmed it holds the message.

    Raises QueueUnavailableError if it could not, so the caller can answer 503 instead of pretending the job
    was queued. The publish blocks while it waits for the ack, so it runs in a worker thread to keep the
    event loop serving other requests in the meantime.
    """

    def _publish():
        return task.apply_async(
            kwargs=kwargs,
            retry=True,
            retry_policy=PUBLISH_RETRY_POLICY,
            confirm_timeout=PUBLISH_CONFIRM_TIMEOUT_SECONDS,
        )

    try:
        result = await asyncio.to_thread(_publish)
    except _BROKER_ERRORS as exc:
        logger.error("RabbitMQ did not confirm the job", task=task.name, error=repr(exc))
        raise QueueUnavailableError(f"RabbitMQ did not take the {task.name} job", original_exception=exc) from exc
    return result.id
