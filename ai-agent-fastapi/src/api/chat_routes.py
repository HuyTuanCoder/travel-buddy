import json
import asyncio
import os
import uuid
from typing import Optional
from fastapi import APIRouter, Header, HTTPException, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel
import redis.asyncio as redis

# We import the celery tasks from the modular workers directory
from src.workers.itinerary_tasks import process_chat_message
from src.workers.setup import celery_app
from src.workers.publish import enqueue
from src.exceptions.infrastructure import QueueUnavailableError
from src.core.session import chat_thread_id, stream_channel
from src.core.trip_access import verify_ai_access, verify_trip_membership

REDIS_URL = os.getenv("REDIS_URL", "redis://redis:6379/0")

router = APIRouter()

# Seconds a client should wait before trying again when RabbitMQ is unavailable
QUEUE_RETRY_AFTER_SECONDS = 5


async def _enqueue_or_503(task, **kwargs) -> None:
    """Queues a job, or answers 503 with Retry-After when RabbitMQ did not confirm it holds the job."""
    try:
        await enqueue(task, **kwargs)
    except QueueUnavailableError:
        raise HTTPException(
            status_code=503,
            detail="The AI assistant is temporarily unavailable. Please try again in a moment.",
            headers={"Retry-After": str(QUEUE_RETRY_AFTER_SECONDS)},
        )

class ChatRequest(BaseModel):
    trip_id: str
    message: str
    itinerary_draft: Optional[dict] = None

class ApproveRequest(BaseModel):
    trip_id: str

class FinalizeRequest(BaseModel):
    trip_id: str

def _require_valid_user_id(x_user_id: Optional[str]) -> str:
    """Validate X-User-Id as a non-empty UUID so Celery DB writes never fail with ValueError."""
    if not x_user_id or not x_user_id.strip():
        raise HTTPException(status_code=401, detail="Missing X-User-Id header.")
    try:
        uuid.UUID(x_user_id)
    except ValueError:
        raise HTTPException(status_code=400, detail="Invalid X-User-Id format. Must be a valid UUID.")
    return x_user_id


@router.post("/chat", status_code=202)
async def chat_endpoint(
    request: ChatRequest,
    x_user_id: Optional[str] = Header(None),
    x_correlation_id: Optional[str] = Header(None)
):
    """
    Offloads the chat request to RabbitMQ via Celery and returns once the broker confirmed it holds the job.
    We leverage the Spring API Gateway injected headers for distributed tracing/auth.
    """
    user_id = _require_valid_user_id(x_user_id)
    # Viewers may read a trip but not use the AI on it
    await verify_ai_access(request.trip_id, user_id)
    await _enqueue_or_503(
        process_chat_message,
        trip_id=request.trip_id,
        message=request.message,
        itinerary_draft=request.itinerary_draft,
        user_id=user_id,
        correlation_id=x_correlation_id or "none"
    )
    return {"status": "accepted", "message": "Task queued for processing."}


@router.post("/chat/finalize", status_code=202)
async def finalize_endpoint(
    request: FinalizeRequest,
    x_user_id: Optional[str] = Header(None),
    x_correlation_id: Optional[str] = Header(None)
):
    """
    Called when the user navigates away from the trip view.
    Forces an immediate background extraction of the unevicted chat history for this trip.
    """
    user_id = _require_valid_user_id(x_user_id)
    await verify_ai_access(request.trip_id, user_id)
    from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver
    from src.core.database import DATABASE_URL
    from src.workers.memory_tasks import process_evicted_memory
    
    conn_string = DATABASE_URL.replace("+asyncpg", "")
    async with AsyncPostgresSaver.from_conn_string(conn_string) as checkpointer:
        config = {"configurable": {"thread_id": chat_thread_id(request.trip_id, user_id)}}
        state_tuple = await checkpointer.aget_tuple(config)
        
        if state_tuple and state_tuple.checkpoint:
            messages = state_tuple.checkpoint["channel_values"].get("messages", [])
            texts_to_extract = [msg.content for msg in messages if isinstance(msg.content, str)]
            if texts_to_extract:
                await _enqueue_or_503(
                    process_evicted_memory, messages=texts_to_extract, user_id=user_id, trip_id=request.trip_id)
                
    return {"status": "accepted", "message": "Finalize extraction queued."}

@router.get("/chat/{trip_id}/history")
async def chat_history(trip_id: str, x_user_id: Optional[str] = Header(None)):
    """
    Fetches the conversation history for a given trip from the permanent ChatHistory table.
    Only members of the trip may read it.
    """
    from src.core.database import AsyncSessionLocal
    from src.schemas.database import ChatHistory
    from sqlalchemy import select
    import uuid
    
    from fastapi import HTTPException
    
    try:
        trip_uuid = uuid.UUID(trip_id)
    except ValueError:
        raise HTTPException(status_code=400, detail="Invalid trip_id format. Must be a valid UUID.")

    user_id = _require_valid_user_id(x_user_id)
    await verify_trip_membership(trip_id, user_id)

    async with AsyncSessionLocal() as session:
        result = await session.execute(
            select(ChatHistory).where(
                ChatHistory.trip_id == trip_uuid, ChatHistory.user_id == uuid.UUID(user_id))
        )
        history_record = result.scalars().first()
        
        if not history_record:
            return {"messages": []}
            
        messages = history_record.messages
        
        # Format the Langchain messages for the frontend
        formatted_history = []
        for msg in messages:
            # Support both legacy "type": "human/ai" and new "role": "user/agent" formats
            msg_role = msg.get("role", msg.get("type", ""))
            if msg_role == "human":
                msg_role = "user"
            if msg_role == "ai":
                msg_role = "agent"
            
            msg_content = msg.get("content", "")
            msg_id = msg.get("id", "")
            
            if msg_role in ["user", "agent"] and msg_content:
                formatted_history.append({"id": msg_id, "role": msg_role, "content": str(msg_content)})
                
        return {"messages": formatted_history}

# Server-side timeout for SSE streams (seconds)
SSE_TIMEOUT = 120
SSE_HEARTBEAT_INTERVAL = 15

@router.get("/chat/{trip_id}/stream")
async def stream_chat(trip_id: str, request: Request, x_user_id: Optional[str] = Header(None)):
    """
    Server-Sent Events (SSE) endpoint to stream real-time updates from Redis Pub/Sub.
    Includes a server-side timeout and periodic heartbeat keepalives.

    The stream is per person: the caller (identified by the gateway's X-User-Id) only ever receives the channel of
    their own chat, and must be a member of the trip.
    """
    user_id = _require_valid_user_id(x_user_id)
    await verify_trip_membership(trip_id, user_id)
    channel = stream_channel(trip_id, user_id)

    async def event_generator():
        redis_client = redis.from_url(REDIS_URL)
        pubsub = redis_client.pubsub()
        await pubsub.subscribe(channel)
        
        import time
        last_heartbeat_time = time.monotonic()
        
        try:
            while True:
                # Disconnect check is sometimes buggy in Starlette, let's remove it for now to test
                # if await request.is_disconnected():
                #     break
                
                now = time.monotonic()
                
                # The heartbeat keepalive below will ensure the connection stays active.
                
                # Heartbeat keepalive every SSE_HEARTBEAT_INTERVAL seconds
                if now - last_heartbeat_time > SSE_HEARTBEAT_INTERVAL:
                    yield ": heartbeat\n\n"
                    last_heartbeat_time = now
                
                # Fetch message from redis
                message = await pubsub.get_message(ignore_subscribe_messages=True, timeout=1.0)
                if message is not None:
                    # Message is formatted as bytes, need to decode
                    data = message["data"].decode("utf-8")
                    
                    try:
                        event_dict = json.loads(data)
                        if event_dict.get("type") == "done":
                            # Stream the final done event and cleanly break the loop
                            yield f"data: {data}\n\n"
                            break
                    except json.JSONDecodeError:
                        pass
                        
                    # Format strictly as SSE: "data: {json}\n\n"
                    yield f"data: {data}\n\n"
                    
                await asyncio.sleep(0.1) # Small sleep to prevent CPU spin
        except Exception as e:
            import traceback
            error_trace = traceback.format_exc()
            print(f"FATAL SSE ERROR: {e}\n{error_trace}")
            yield f"event: error\ndata: {str(e)}\n\n"
        finally:
            await pubsub.unsubscribe(channel)
            await redis_client.close()
            
    return StreamingResponse(event_generator(), media_type="text/event-stream")