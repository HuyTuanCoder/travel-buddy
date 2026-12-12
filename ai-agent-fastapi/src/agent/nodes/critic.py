from pydantic import BaseModel, Field
from langchain_core.messages import SystemMessage, RemoveMessage, ToolMessage, AIMessage
import structlog
import asyncio
import os

from src.schemas.agent import AgentState
from src.core.config import get_llm
from src.core.telemetry import publish_thought
from src.core.session import stream_channel_for
from langchain_core.runnables import RunnableConfig
from src.core.error_handlers import node_error_boundary

logger = structlog.get_logger(__name__)

class CriticEvaluation(BaseModel):
    is_valid: bool = Field(
        description="True if the itinerary is flawless and adheres to all constraints. False if there are logical errors or rule violations."
    )
    feedback: str = Field(
        description="If invalid, provide strict, scathing feedback on exactly what went wrong and how to fix it. If valid, leave empty."
    )

@node_error_boundary
async def evaluate_itinerary(state: AgentState, config: RunnableConfig):
    """
    Gate 3: The Critic Node (Reflexion).
    Evaluates the agent's work. If it fails, it violently loops back to the agent.
    Also implements the Intra-Turn State Collapser to prevent OOM errors.
    """
    thread_id = config.get("configurable", {}).get("thread_id", "")
    if thread_id:
        await publish_thought(stream_channel_for(config), "Critic evaluating proposed itinerary against constraints...")

    messages = state.get("messages", [])
    retry_count = state.get("retry_count", 0)
    itinerary_draft = state.get("itinerary_draft", {})
    
    # 1. FAILSAFE: If we hit 3 retries, force a pass to avoid infinite loop
    if retry_count >= 3:
        logger.warning("CRITIC FAILSAFE: Max retries (3) hit. Forcing approval to prevent infinite loop.")
        return {
            "critic_feedback": "",
            # We don't increment retry_count here, just let it pass
        }
        
    llm = get_llm(temperature=0)
    
    structured_llm = llm.with_structured_output(CriticEvaluation)
    
    # Reconstruct the full conversation context for the Critic
    from src.agent.utils import get_conversational_transcript
    context_str = get_conversational_transcript(messages, turns=5)
    
    import json
    draft_str = json.dumps(itinerary_draft, indent=2) if itinerary_draft else "{}"
    user_modifications = state.get("user_modifications", {})
    user_mod_context = json.dumps(user_modifications, indent=2) if user_modifications else "{}"
    
    rag_context = state.get("rag_context", "")
    rag_injection = f"\n{rag_context}\n" if rag_context else ""
    
    system_prompt = f"""
    You are a ruthless, world-class Travel Critic.
    Review the Agent's proposed actions and the current ITINERARY DRAFT below.
    {rag_injection}
    
    USER MODIFICATIONS METADATA (Hierarchy of Truth - Level 2):
    {user_mod_context}
    
    Check for:
    1. Geographic impossibilities (e.g., driving from NY to London).
    2. Scheduling impossibilities (e.g., visiting a museum at 3:00 AM).
    3. SEMANTIC VIOLATIONS: Does the draft actually align with what the user requested in the conversation log? If they asked for cheap vegan food, and the draft contains an expensive steakhouse, REJECT IT.
    
    CRITICAL INSTRUCTIONS:
    1. Hierarchy of Truth: 
       - LEVEL 1 (Highest): The User's Latest Request.
       - LEVEL 2: The USER MODIFICATIONS METADATA. If a stop has `isUserModified: true` in this JSON, the user explicitly dragged/edited it. DO NOT REJECT the draft based on a user-modified stop being "illogical" unless it directly violates the Level 1 latest request. The user is the ultimate authority.
    2. PINPOINT FEEDBACK: When rejecting a draft, DO NOT give vague feedback like "the timing is bad". You MUST pinpoint the exact location of the error so the Planner can fix it efficiently without deleting the whole draft. (e.g. "On Day 3, Stop 5 (Beach), you scheduled it at 2 AM which is illogical. Please update the time for Stop 5.")
    
    SPECIAL RULE 1: IMMUTABLE TRIP METADATA. The Agent's tools can ONLY modify the actual stops/places. Top-level trip metadata (like 'trip name' and 'timezone') are enforced by the database when the user created the trip, and the Agent physically CANNOT change or remove them. If the user asks to change or ignore the timezone or trip name, DO NOT reject the draft just because that metadata is still present. The Agent only needs to acknowledge it in chat.
    
    SPECIAL RULE 2: THE CONSULTATION PHASES (DO NOT PENALIZE CHATTING). The Agent operates in 4 strict phases: Discovery, Gathering, Drafting, and Refinement. If the Agent is actively asking the user questions, gathering timing preferences, or presenting options (Phase 1 or 2), you MUST APPROVE (is_valid: true). Do NOT reject a response for lacking draft updates unless the user EXPLICITLY ordered the AI to draft the schedule right now, and the AI completely failed to do so. The Agent is BANNED from drafting during the gathering phases, so you must not penalize it for obeying this rule!
    
    Current Itinerary Draft:
    {draft_str}
    
    Recent Conversation Log:
    {context_str}
    
    If it is flawless, set is_valid to true.
    If it has errors or semantic violations, set is_valid to false and provide scathing, explicit instructions on how the agent must fix it.
    
    1-SHOT EXAMPLE OF PERFECT CRITIQUE:
    Draft: User is going to Tokyo. Added a stop to visit a museum at 3:00 AM.
    Constraint Log: User wants a cheap trip.
    Output:
    {{
      "is_valid": false,
      "feedback": "CRITICAL ERROR: You scheduled a museum visit at 3:00 AM! Museums are closed. Furthermore, you failed to check if the museum is cheap. Delete this stop immediately, call search_web to find cheap museums open during the day, and draft a new stop."
    }}
    """
    
    logger.info(f"Critic Node: Evaluating draft (Retry {retry_count}/3)...")
    # Async boundary: ainvoke yields the Celery worker's event loop while Gemini responds
    evaluation = await structured_llm.ainvoke(system_prompt)
    
    # Fallback for Gemini returning a raw dict instead of Pydantic model
    if isinstance(evaluation, dict):
        is_valid = evaluation.get("is_valid", True)
        feedback = evaluation.get("feedback", "")
    else:
        is_valid = getattr(evaluation, "is_valid", True)
        feedback = getattr(evaluation, "feedback", "")
    
    if is_valid:
        logger.info("Critic Node: APPROVED.")
        return {"critic_feedback": ""}
    else:
        logger.warning(f"Critic Node: REJECTED. Feedback: {feedback}")
        
        if thread_id:
            await publish_thought(stream_channel_for(config), f"\n\n> Critic Rejected Itinerary:\n> {feedback}\n")
        
        # --- THE INTRA-TURN STATE COLLAPSER ---
        # If the critic rejects, we delete the bad final AI message so it can try again
        # WITHOUT wiping the successful tools it used in previous loops.
        drop_commands = []
        if messages and messages[-1].type == "ai":
            if messages[-1].id:
                drop_commands.append(RemoveMessage(id=messages[-1].id))
        
        return {
            "critic_feedback": f"CRITIC REJECTION: {feedback}",
            "retry_count": retry_count + 1,
            "messages": drop_commands # This physically deletes the bad AI response
        }