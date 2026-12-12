"""
Who a chat belongs to.

A trip has one chat PER PERSON: your conversation, your streamed replies and your agent state are not shared
with the other members. Everything that used to be keyed by ``trip_id`` alone is keyed by this pair instead.

* ``thread_id``  - the LangGraph checkpoint thread (the agent's own state for this person on this trip).
* ``stream:...`` - the Redis Pub/Sub channel the browser's SSE connection listens on.

``trip_id`` stays available separately in the run config, because trip-scoped data such as long-term memory
is still scoped to the trip, not to the chat.
"""


def chat_thread_id(trip_id: str, user_id: str) -> str:
    """The checkpoint thread of one person's chat on one trip."""
    return f"{trip_id}:{user_id}"


def stream_channel(trip_id: str, user_id: str) -> str:
    """The Redis Pub/Sub channel carrying one person's streamed replies for one trip."""
    return f"stream:{chat_thread_id(trip_id, user_id)}"


def chat_run_config(trip_id: str, user_id: str) -> dict:
    """The ``configurable`` part of a LangGraph run config for one person's chat on one trip."""
    return {"thread_id": chat_thread_id(trip_id, user_id), "trip_id": trip_id, "user_id": user_id}


def stream_channel_for(config: dict) -> str:
    """
    The channel to publish progress to, from a LangGraph run config.

    Derived from ``trip_id`` and ``user_id`` rather than ``thread_id`` because the worker may swap the thread id
    for a fresh one after a crash, while the browser stays subscribed to the original channel. Configs that carry
    only a ``thread_id`` (older callers, tests) fall back to it.
    """
    configurable = (config or {}).get("configurable", {})
    trip_id, user_id = configurable.get("trip_id"), configurable.get("user_id")
    if trip_id and user_id:
        return stream_channel(trip_id, user_id)
    return f"stream:{configurable.get('thread_id', '')}"
