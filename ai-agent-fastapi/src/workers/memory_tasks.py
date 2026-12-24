import asyncio
import logging

from celery import shared_task

from src.memory.embeddings import embed_text
from src.memory.extractor import extract_from_messages
from src.memory.vector_db import get_all_facts, upsert_fact

logger = logging.getLogger(__name__)

async def _process_evicted_memory(messages: list[str], user_id: str, trip_id: str):
    """
    Async implementation of the Delta Extraction memory process.
    """
    logger.info(f"Processing {len(messages)} evicted messages for memory extraction...")
    
    # 1. Delta Extraction: Fetch current facts to maintain context
    current_facts = get_all_facts(user_id)
    
    # 2. Extract facts via Pure LLM Pipeline
    facts = extract_from_messages(messages, current_facts=current_facts)
    
    # 3. Embed and Upsert each fact
    for fact in facts:
        # Embed the raw quote for semantic search later
        vector = embed_text(fact.raw_quote)
        
        # Upsert into Qdrant (using deterministic UUIDs for permanent facts)
        upsert_fact(fact, user_id, trip_id, vector)
        
    logger.info(f"Successfully saved {len(facts)} facts to long-term memory.")

# reject_on_worker_lost: a job whose worker process dies goes back to the queue and runs again. Safe here,
# unlike a chat turn, because nothing has been shown to anyone and facts are upserted under stable ids.
@shared_task(name="process_evicted_memory", reject_on_worker_lost=True)
def process_evicted_memory(messages: list[str], user_id: str, trip_id: str):
    """
    Celery task that runs the async memory extraction pipeline.
    This is completely decoupled from the main LangGraph execution.
    """
    asyncio.run(_process_evicted_memory(messages, user_id, trip_id))
