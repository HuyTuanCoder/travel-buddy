import logging
import os
import time
import uuid
from urllib.parse import urlparse

from qdrant_client import QdrantClient
from qdrant_client.http.models import (
    Distance,
    FieldCondition,
    Filter,
    MatchValue,
    PointStruct,
    Range,
    VectorParams,
)

from src.schemas.memory import ExtractedFact

logger = logging.getLogger(__name__)

# Parse QDRANT_URL (e.g. "http://qdrant:6333") into host and port
_qdrant_url = os.getenv("QDRANT_URL", "http://localhost:6333")
_parsed = urlparse(_qdrant_url)
QDRANT_HOST = _parsed.hostname or "localhost"
QDRANT_PORT = _parsed.port or 6333
COLLECTION_NAME = "travel_buddy_memory"

_client = None

def get_qdrant_client() -> QdrantClient:
    global _client
    if _client is None:
        logger.info(f"Connecting to Qdrant at {QDRANT_HOST}:{QDRANT_PORT}...")
        _client = QdrantClient(host=QDRANT_HOST, port=QDRANT_PORT)
        
        # Ensure collection exists
        if not _client.collection_exists(collection_name=COLLECTION_NAME):
            _client.create_collection(
                collection_name=COLLECTION_NAME,
                vectors_config=VectorParams(size=384, distance=Distance.COSINE),
            )
            logger.info(f"Created Qdrant collection: {COLLECTION_NAME}")
    return _client

def upsert_fact(fact: ExtractedFact, user_id: str, trip_id: str, vector: list[float]):
    """
    Overwrites structured facts using a deterministic UUID keyed by topic to prevent duplicates
    without clobbering distinct facts in the same category.
    """
    client = get_qdrant_client()
    normalized_topic = fact.topic.strip().lower()
    
    # Include normalized topic so distinct dietary/budget constraints do not overwrite one another
    if fact.permanence.value == "PERMANENT":
        hash_string = f"user_{user_id}_category_{fact.category.value}_topic_{normalized_topic}"
    else:
        hash_string = f"trip_{trip_id}_category_{fact.category.value}_topic_{normalized_topic}"
        
    # Generate UUID5 based on a custom namespace (using DNS as dummy namespace)
    point_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, hash_string))
    
    payload = fact.model_dump()
    payload["user_id"] = user_id
    payload["trip_id"] = trip_id
    
    client.upsert(
        collection_name=COLLECTION_NAME,
        points=[
            PointStruct(
                id=point_id,
                vector=vector,
                payload=payload
            )
        ]
    )
    logger.info(f"Upserted fact {fact.category.value} into Qdrant point {point_id}")

def search_memories(
    query_vector: list[float],
    user_id: str,
    limit: int = 5,
    time_range_days: int = None,
    trip_id: str = None,
) -> list[dict]:
    """
    Performs semantic vector search across memories while isolating TEMPORARY facts per trip_id.
    """
    client = get_qdrant_client()
    
    must_conditions = [
        FieldCondition(
            key="user_id",
            match=MatchValue(value=user_id)
        )
    ]

    if trip_id:
        must_conditions.append(
            Filter(
                should=[
                    FieldCondition(
                        key="permanence",
                        match=MatchValue(value="PERMANENT"),
                    ),
                    Filter(
                        must=[
                            FieldCondition(
                                key="permanence",
                                match=MatchValue(value="TEMPORARY"),
                            ),
                            FieldCondition(
                                key="trip_id",
                                match=MatchValue(value=trip_id),
                            ),
                        ]
                    ),
                ]
            )
        )
    
    if time_range_days is not None and time_range_days > 0:
        cutoff_time = time.time() - (time_range_days * 86400)
        must_conditions.append(
            FieldCondition(
                key="timestamp",
                range=Range(gte=cutoff_time)
            )
        )
    
    search_result = client.query_points(
        collection_name=COLLECTION_NAME,
        query=query_vector,
        query_filter=Filter(
            must=must_conditions
        ),
        limit=limit
    )
    
    return [hit.payload for hit in search_result.points]

def get_all_facts(user_id: str) -> list[dict]:
    """
    Retrieves all current facts for a user to be passed as context for Delta Extraction.
    """
    client = get_qdrant_client()
    
    result, _ = client.scroll(
        collection_name=COLLECTION_NAME,
        scroll_filter=Filter(
            must=[
                FieldCondition(
                    key="user_id",
                    match=MatchValue(value=user_id)
                )
            ]
        ),
        limit=100,
        with_payload=True,
        with_vectors=False
    )
    
    return [point.payload for point in result]
