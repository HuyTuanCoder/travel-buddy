import os
import json
import uuid
import asyncio
from sqlalchemy import text
from src.core.database import AsyncSessionLocal
from src.core.session import chat_run_config, chat_thread_id
import structlog
import redis.asyncio as redis
from celery import shared_task

from src.agent.graph import build_graph
from src.core.database import DATABASE_URL
from src.core.config import settings
from src.core.telemetry import publish_thought, publish_token, publish_event, _get_redis
from src.core.streamer import AgentStreamer
from src.core.error_handlers import celery_agent_boundary, close_out_interrupted_turn
from src.exceptions.agent import LLMCoreError, GraphStateError

REDIS_URL = settings.REDIS_URL
logger = structlog.get_logger(__name__)


def _build_graph_inputs(message: str, itinerary_draft: dict | None) -> dict:
    """
    Builds the per-turn LangGraph input. The frontend workspace is the single source of truth, so the
    draft is ALWAYS overwritten: a missing draft (None, sent outside draft mode) resets the checkpointed
    draft to empty instead of leaving the previous turn's draft visible to the agent.
    """
    inputs: dict = {"messages": [("user", message)]}
    if isinstance(itinerary_draft, dict) and "itinerary" in itinerary_draft:
        inputs["itinerary_draft"] = itinerary_draft.get("itinerary") or {}
        inputs["user_modifications"] = itinerary_draft.get("metadata") or {}
    elif itinerary_draft is not None:
        inputs["itinerary_draft"] = itinerary_draft
        inputs["user_modifications"] = {}
    else:
        inputs["itinerary_draft"] = {}
        inputs["user_modifications"] = {}
    return inputs


# ---------------------------------------------------------
# Core Async Handlers that run LangGraph
# ---------------------------------------------------------
@celery_agent_boundary
async def _run_chat(trip_id: str, message: str, user_id: str, correlation_id: str, itinerary_draft: dict, streamer: AgentStreamer):
    log = logger.bind(thread_id=trip_id, user_id=user_id, correlation_id=correlation_id)
    log.info("Starting AI chat task")
    
    await streamer.stream_thought("AI is processing your request...")

    from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver

    conn_string = DATABASE_URL.replace("+asyncpg", "")
    async with AsyncPostgresSaver.from_conn_string(conn_string) as checkpointer:
        app_graph = build_graph(checkpointer)
        
        inputs = _build_graph_inputs(message, itinerary_draft)
        
        config_thread = chat_thread_id(trip_id, user_id)
        config = {
            "configurable": chat_run_config(trip_id, user_id),
            "metadata": {
                "langfuse_user_id": user_id,
                "langfuse_session_id": config_thread,
                "correlation_id": correlation_id,
            }
        }

        from src.core.langfuse_compat import CallbackHandler
        langfuse_handler = CallbackHandler()
        config["callbacks"] = [langfuse_handler]
        
        # --- Time Travel Rollback for Crash Recovery ---
        import uuid
        current_state = await app_graph.aget_state(config)
        if current_state.next:
            log.warning(f"Thread {trip_id} is in a poisoned state (crashed at {current_state.next}). Initiating Time Travel Rollback.")
            healthy_config = None
            async for past_state in app_graph.aget_state_history(config):
                if not past_state.next:
                    healthy_config = past_state.config
                    break
            
            if healthy_config:
                config = healthy_config
                log.info(f"Successfully rolled back thread {trip_id} to last healthy checkpoint.")
            else:
                log.error("No healthy checkpoint found. Thread is unrecoverable. Resetting thread.")
                config["configurable"]["thread_id"] = f"{config_thread}-reset-{uuid.uuid4().hex[:8]}"
        # -----------------------------------------------

        log.info("Invoking LangGraph with streaming")
        text_buffer = ""
    
        async for event in app_graph.astream_events(inputs, config=config, version="v2"):
            kind = event["event"]
            node_name = event["metadata"].get("langgraph_node")
        
            if kind == "on_chat_model_stream":
                content = event["data"]["chunk"].content
                if content and isinstance(content, str):
                    if node_name in ["speaker", "early_exit"]:
                        await streamer.stream_token(content)
                    elif node_name == "executor":
                        text_buffer += content
                    
            elif kind == "on_chat_model_end":
                if node_name == "executor":
                    if text_buffer.strip():
                        await streamer.stream_thought(text_buffer.strip())
                        text_buffer = ""
            elif kind == "on_tool_start":
                await streamer.stream_tool_start(event['name'])
            elif kind == "on_tool_end":
                tool_output = event["data"].get("output")
                if tool_output:
                    content = str(getattr(tool_output, "content", tool_output)).strip()
                    status = "FAILED" if not content or content == "[]" or content.startswith("Error:") else "SUCCESS"
                    
                    if status == "SUCCESS" and event["name"].startswith("draft_"):
                        import json
                        try:
                            action_json = json.loads(content)
                            print(f"DRAFT UPDATE SENT: {action_json}")
                            await streamer.stream_draft_update(action_json)
                        except Exception as e:
                            print(f"JSON ERROR: {e}, content: {content}")

                    await streamer.stream_tool_result(event['name'], content, status)

        # Check if paused before a tool execution
        state = await app_graph.aget_state(config)
        
        if state.next and "tools" in state.next:
            import json
            last_msg = state.values["messages"][-1]
            await publish_event(streamer.pubsub_channel, "tool_call", json.dumps([{
                "name": tool_call.get("name"),
                "args": tool_call.get("args")
            } for tool_call in getattr(last_msg, "tool_calls", [])]))
        
        log.info("Chat task completed successfully")
        
        # Ensure Langfuse telemetry background threads finish uploading using the CallbackHandler
        if hasattr(langfuse_handler, "flush"):
            langfuse_handler.flush()
                


# How long Redis remembers that a run has started. Far longer than any turn can take or wait in the queue.
CHAT_RUN_CLAIM_TTL_SECONDS = 24 * 60 * 60


async def _claim_chat_run(run_id: str) -> bool:
    """
    Marks a run as started, and says whether this delivery is the first one to get here.

    SET with NX is a single atomic step in Redis: of all the deliveries of one job, exactly one sees the key
    missing and creates it. Every later delivery of the same job (after its worker died) finds the key.
    If Redis cannot answer, the turn runs anyway: replaying a turn is the lesser harm than refusing it.
    """
    try:
        redis_client = await _get_redis()
        return bool(await redis_client.set(f"chat-run:{run_id}", "started", nx=True, ex=CHAT_RUN_CLAIM_TTL_SECONDS))
    except Exception as err:
        logger.warning("Could not claim the chat run in Redis; running it anyway", run_id=run_id, error=repr(err))
        return True


async def _handle_chat_message(run_id: str, trip_id: str, message: str, user_id: str, correlation_id: str,
                               itinerary_draft: dict | None):
    """Runs a turn the first time it is delivered; a later delivery means it was cut off, so close it out."""
    if await _claim_chat_run(run_id):
        await _run_chat(trip_id, message, user_id, correlation_id, itinerary_draft, run_id=run_id)
    else:
        await close_out_interrupted_turn(trip_id, message, user_id, correlation_id, run_id)


# ---------------------------------------------------------
# Celery Sync Wrappers (The entrypoints for RabbitMQ)
# ---------------------------------------------------------
# reject_on_worker_lost: if the child process running a turn dies (killed, out of memory, crashed), the job
# goes back to the queue instead of being acknowledged and lost; with acks_late it is only acknowledged once
# it finished. The quorum queue's delivery limit (setup.py) stops a job that kills its worker every time.
#
# acks_on_failure_or_timeout=False: a turn that hits the hard time limit (task_time_limit) is killed before it
# can send "done". Celery would acknowledge it, leaving the spinner turning. Instead the job goes back to the
# queue, and its redelivery finds the run already claimed and closes the turn out, as for a dead worker.
# Celery requeues before it kills the stuck child, so for a moment both exist; the stuck one is stuck, and a
# turn it did finish saving is recognised by the close-out, which then only sends "done".
# The same flag makes an exception that escapes the task (the boundary catches the agent's own) dead-letter
# the job to chat.dead-letter instead of acknowledging and losing it.
@shared_task(name="process_chat_message", bind=True, reject_on_worker_lost=True, acks_on_failure_or_timeout=False)
def process_chat_message(self, trip_id: str, message: str, user_id: str, correlation_id: str, itinerary_draft: dict = None):
    # This runs inside the Celery worker process. The job id stays the same on every delivery of this
    # message, so it serves as the run id.
    run_id = self.request.id or str(uuid.uuid4())
    asyncio.run(_handle_chat_message(run_id, trip_id, message, user_id, correlation_id, itinerary_draft))
