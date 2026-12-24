from __future__ import annotations

import logging
from typing import TYPE_CHECKING

from langchain_core.messages import RemoveMessage
from langgraph.graph import END, START, StateGraph
from langgraph.prebuilt import ToolNode

if TYPE_CHECKING:
    from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver

from langchain_core.runnables import RunnableConfig

from src.agent.nodes.critic import evaluate_itinerary
from src.agent.nodes.early_exit import early_exit_node
from src.agent.nodes.llm_node import call_executor
from src.agent.nodes.planner import plan_itinerary
from src.agent.nodes.rag_injector import inject_memories
from src.agent.nodes.reflection import reflection_node
from src.agent.nodes.router import semantic_router
from src.agent.nodes.speaker import call_speaker
from src.agent.nodes.validator import validate_tool_call
from src.agent.tools.discovery import find_and_register_place, read_webpage, search_web
from src.agent.tools.draft import (
    draft_add_day,
    draft_add_stop,
    draft_move_stop,
    draft_remove_day,
    draft_remove_stop,
    draft_restore_day,
    draft_restore_stop,
    draft_swap_days,
    draft_update_stop,
)
from src.agent.tools.memory import search_past_conversations
from src.core.error_handlers import node_error_boundary
from src.core.session import stream_channel_for
from src.core.telemetry import publish_thought
from src.schemas.agent import AgentState
from src.workers.memory_tasks import process_evicted_memory

logger = logging.getLogger(__name__)

# custom router to check if llm try to call a tool
def route_from_executor(state: AgentState):
    last_message = state["messages"][-1]
    if hasattr(last_message, "tool_calls") and last_message.tool_calls:
        return "validator" # Go to Validator for Schema Check
    return "critic" # No tools, go to Gate 3: Critic Node for draft evaluation

def _pending_tool_calls(messages: list):
    """
    Returns (latest_ai_message, unanswered_tool_calls). A tool call is unanswered when no ToolMessage
    with its id follows the AIMessage that issued it (the validator answers rejected calls with an
    error ToolMessage, so those are NOT pending).
    """
    answered_ids: set[str] = set()
    for msg in reversed(messages):
        if msg.type == "tool":
            answered_ids.add(msg.tool_call_id)
        elif msg.type == "ai":
            pending = [tc for tc in (getattr(msg, "tool_calls", None) or []) if tc["id"] not in answered_ids]
            return msg, pending
    return None, []

# custom router after the validator: run auto_tools only if some tool call still has no ToolMessage
def router_from_validator(state: AgentState):
    # The validator appends error ToolMessages for rejected calls, so messages[-1] is not the AIMessage
    # when only some calls failed. Scan back to the AIMessage and look for unanswered tool_call ids.
    _, pending = _pending_tool_calls(state["messages"])
    if pending:
        return "auto_tools"
    return "executor"

# custom router to check if Critic approved or rejected
def route_from_critic(state: AgentState):
    if state.get("critic_feedback"):
        # Critic rejected. Bounce back to agent to fix.
        return "executor"
    return "speaker" # Approved final text. Go to Speaker to synthesize response.

# custom router to check if auto_tools returned an empty/error result
def route_after_auto_tools(state: AgentState):
    messages = state.get("messages", [])
    if not messages:
        return "executor"
    
    last_message = messages[-1]
    if last_message.type == "tool":
        content = str(last_message.content).strip()
        # Trigger reflection if the tool returned an empty array, empty string, or an explicit Error
        if not content or content == "[]" or content.startswith("Error:"):
            return "reflection"
            
    return "executor"

_TOOL_NODE = ToolNode([
    search_web, read_webpage, find_and_register_place, search_past_conversations,
    draft_add_stop, draft_remove_stop, draft_update_stop, draft_move_stop,
    draft_add_day, draft_remove_day, draft_restore_day, draft_restore_stop, draft_swap_days
])

async def run_pending_tools(state: AgentState, config: RunnableConfig):
    """
    Executes ONLY the tool calls of the latest AIMessage that have no ToolMessage yet.
    ToolNode on its own runs every tool call on the AIMessage, which would re-execute calls the
    validator already rejected (and stream them to the UI as successful draft updates).
    """
    ai_message, pending = _pending_tool_calls(state.get("messages", []))
    if not pending:
        return {"messages": []}
    trimmed = ai_message.model_copy(update={"tool_calls": pending})
    # Concurrency: ToolNode fans the pending calls out in parallel (sync tools run in the thread pool,
    # async tools as concurrent tasks); this await resumes once every pending call has produced a ToolMessage.
    return await _TOOL_NODE.ainvoke({"messages": [trimmed]}, config)

@node_error_boundary
async def memory_manager(state: AgentState, config: RunnableConfig):
    """
    Tier 1 Context Window Manager.
    Evicts oldest messages based on Token Count to prevent parallel tool calls from wiping history.
    """
    messages = state.get("messages", [])
    if not messages:
        return {"messages": []}

    # Exclude the leading SystemMessage so prompt size does not trigger premature eviction loops
    start_idx = 1 if messages[0].type == "system" else 0

    # 1 token ~= 4 chars roughly across conversational/tool messages only
    total_chars = sum(len(str(msg.content)) for msg in messages[start_idx:] if msg.content)
    estimated_tokens = total_chars // 4

    if estimated_tokens <= 4000:
        return {"messages": []}

    logger.info(f"Context window exceeded 4000 tokens (est: {estimated_tokens}). Sweeping older messages.")

    # Find how many messages to drop from the front to bring tokens down to ~2000
    chars_to_drop = (estimated_tokens - 2000) * 4
    dropped_chars = 0
    num_to_drop = 0

    for i in range(start_idx, len(messages)):
        if dropped_chars >= chars_to_drop:
            break
        dropped_chars += len(str(messages[i].content)) if messages[i].content else 0
        num_to_drop += 1

    drop_end = start_idx + num_to_drop
    # Extend cutoff past any trailing ToolMessages so a dropped AIMessage(tool_calls) never orphans results
    while drop_end < len(messages) and getattr(messages[drop_end], "type", None) == "tool":
        drop_end += 1

    messages_to_drop = messages[start_idx:drop_end]
    drop_commands = [RemoveMessage(id=msg.id) for msg in messages_to_drop if msg.id]
    
    # --- Tier 0.5: Narrative Summarizer ---
    existing_summary = state.get("running_summary", "")
    from src.agent.utils import get_conversational_transcript
    from src.core.config import get_llm
    
    transcript_of_dropped = get_conversational_transcript(messages_to_drop, turns=10, tool_preview_chars=1500)
    new_summary = existing_summary
    
    if transcript_of_dropped:
        logger.info("Generating narrative summary of evicted messages...")
        llm = get_llm(temperature=0)
        prompt = f"""
You are the Narrative Memory Engine for an AI Travel Agent.
You are receiving a batch of older messages that are about to be deleted from the context window.
You must update the existing RUNNING_SUMMARY with the new events.

CRITICAL INSTRUCTIONS:
1. NEVER write vague summaries like "The agent discussed museums."
2. You MUST preserve hard data discovered by the agent. If the agent used a tool to find that the Louvre opens at 9 AM and costs 22 Euros, your summary MUST include "Louvre: 9 AM, 22 Euros".
3. You MUST preserve user decisions. If the user rejected a hotel, state exactly why (e.g., "User rejected Hotel X because it lacks a gym").

EXISTING SUMMARY:
{existing_summary}

NEW MESSAGES TO INCORPORATE:
{transcript_of_dropped}

1-SHOT EXAMPLE OF A PERFECT SUMMARY UPDATE:
Existing: The user is planning a trip to Tokyo.
New Messages:
USER: I want to visit a museum tomorrow.
SYSTEM: [Tool 'search_web' completed. Result: The Mori Art Museum opens at 10 AM and costs 2000 Yen.]
AGENT: The Mori Art Museum is a great choice! It opens at 10 AM and tickets are 2000 Yen.
Output: The user is planning a trip to Tokyo and wants to visit a museum. The agent found the Mori Art Museum, which opens at 10 AM (2000 Yen).

Return ONLY the updated paragraph.
"""
        new_summary = (await llm.ainvoke(prompt)).content
            
    # Send texts to Celery for Tier 2 Delta Extraction
    texts_to_extract = [msg.content for msg in messages_to_drop if isinstance(msg.content, str)]
    
    user_id = config.get("configurable", {}).get("user_id", "default_user")
    # trip_id scopes long-term memory; thread_id is the per-person chat and may carry a user suffix
    trip_id = config.get("configurable", {}).get("trip_id") or config.get("configurable", {}).get("thread_id", "default_trip")
    
    if texts_to_extract:
        if trip_id != "default_trip":
            await publish_thought(stream_channel_for(config), f"\n\n> Archiving {len(texts_to_extract)} old messages to Long-Term Memory...\n")
                
        # Fire and forget async Celery task
        process_evicted_memory.delay(texts_to_extract, user_id, trip_id)
        
    return {"messages": drop_commands, "running_summary": new_summary}

def build_graph(checkpointer: AsyncPostgresSaver | None = None):
    # initial graph with specific state (memory)
    builder = StateGraph(AgentState)

    # add our nodes
    builder.add_node("semantic_router", semantic_router)
    builder.add_node("early_exit", early_exit_node)
    builder.add_node("rag_injector", inject_memories)
    builder.add_node("planner", plan_itinerary)
    builder.add_node("executor", call_executor)
    builder.add_node("speaker", call_speaker)
    builder.add_node("auto_tools", run_pending_tools)
    builder.add_node("validator", validate_tool_call)
    builder.add_node("critic", evaluate_itinerary)
    builder.add_node("reflection", reflection_node)
    builder.add_node("memory_manager", memory_manager)

    # draw the entry edge -> goes to Router first
    builder.add_edge(START, "semantic_router")
    
    # conditional edge from router
    def route_from_start(state: AgentState):
        intent = state.get("intent", "TRAVEL_PLANNING")
        if intent in ["TRAVEL_PLANNING", "TRAVEL_PLANNING_RESET"]:
            return "rag_injector"
        return "early_exit"
        
    builder.add_conditional_edges("semantic_router", route_from_start)
    builder.add_edge("early_exit", END)
    
    # RAG -> Planner -> Executor
    builder.add_edge("rag_injector", "planner")
    builder.add_edge("planner", "executor")

    # conditional edge from executor
    builder.add_conditional_edges("executor", route_from_executor)
    
    # conditional edge from validator
    builder.add_conditional_edges("validator", router_from_validator)

    # conditional edge from critic
    builder.add_conditional_edges("critic", route_from_critic)
    
    # route from auto_tools conditionally to reflection on failure
    builder.add_conditional_edges("auto_tools", route_after_auto_tools)
    builder.add_edge("reflection", "executor")
    
    # Speaker to memory manager
    builder.add_edge("speaker", "memory_manager")
    
    # memory manager always ends
    builder.add_edge("memory_manager", END)

    return builder.compile(checkpointer=checkpointer)
