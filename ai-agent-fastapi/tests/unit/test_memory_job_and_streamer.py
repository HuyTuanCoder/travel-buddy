"""
The memory job (fetch known facts, extract new ones, embed, upsert), the embedding model's load-once cache,
and the exact events AgentStreamer puts on the Redis channel the browser reads.
"""

from types import SimpleNamespace

import numpy as np
import pytest

import src.core.streamer as streamer_module
import src.memory.embeddings as embeddings
import src.workers.memory_tasks as memory_tasks
from src.core.streamer import AgentStreamer

USER = "22222222-2222-2222-2222-222222222222"
TRIP = "11111111-1111-1111-1111-111111111111"


# ---------------------------------------------------------------------------
# Memory job
# ---------------------------------------------------------------------------


@pytest.fixture
def memory_pipeline(monkeypatch):
    """Replaces Qdrant, the extractor LLM and the embedding model with recorders."""
    calls = SimpleNamespace(extract=[], embed=[], upsert=[], known=[{"topic": "Sushi"}], fail_embed_on=None)
    facts = [SimpleNamespace(topic="Ramen", raw_quote="I love ramen"), SimpleNamespace(topic="Hikes", raw_quote="no long hikes")]

    def extract(messages, current_facts=None):
        calls.extract.append((messages, current_facts))
        return facts

    def embed(text):
        if text == calls.fail_embed_on:
            raise RuntimeError("model crashed")
        calls.embed.append(text)
        return [float(len(text))]

    monkeypatch.setattr(memory_tasks, "get_all_facts", lambda user_id: calls.known if user_id == USER else [])
    monkeypatch.setattr(memory_tasks, "extract_from_messages", extract)
    monkeypatch.setattr(memory_tasks, "embed_text", embed)
    monkeypatch.setattr(memory_tasks, "upsert_fact", lambda fact, user_id, trip_id, vector: calls.upsert.append((fact.topic, user_id, trip_id, vector)))
    return calls


async def test_memory_job_extracts_against_known_facts_and_saves_each_new_fact(memory_pipeline):
    await memory_tasks._process_evicted_memory(["user: I love ramen"], USER, TRIP)

    # Known facts go to the extractor, so it returns only what is new or changed (delta extraction)
    assert memory_pipeline.extract == [(["user: I love ramen"], [{"topic": "Sushi"}])]
    # The user's own words are embedded, so later searches match how they talk
    assert memory_pipeline.embed == ["I love ramen", "no long hikes"]
    assert memory_pipeline.upsert == [
        ("Ramen", USER, TRIP, [12.0]),
        ("Hikes", USER, TRIP, [13.0]),
    ]


async def test_a_failure_partway_fails_the_job_instead_of_reporting_success(memory_pipeline):
    memory_pipeline.fail_embed_on = "no long hikes"

    with pytest.raises(RuntimeError, match="model crashed"):
        await memory_tasks._process_evicted_memory(["user: hi"], USER, TRIP)

    # The first fact is already saved. A retry saves it again under the same id, which is why rerunning is safe.
    assert [topic for topic, *_ in memory_pipeline.upsert] == ["Ramen"]


async def test_nothing_new_saves_nothing(memory_pipeline, monkeypatch):
    monkeypatch.setattr(memory_tasks, "extract_from_messages", lambda messages, current_facts=None: [])

    await memory_tasks._process_evicted_memory(["user: ok"], USER, TRIP)

    assert memory_pipeline.embed == [] and memory_pipeline.upsert == []


def test_the_celery_task_runs_the_pipeline_to_completion(memory_pipeline):
    memory_tasks.process_evicted_memory(["user: I love ramen"], USER, TRIP)

    assert len(memory_pipeline.upsert) == 2


# ---------------------------------------------------------------------------
# Embeddings
# ---------------------------------------------------------------------------


class FakeSentenceTransformer:
    loads = 0

    def __init__(self, name):
        FakeSentenceTransformer.loads += 1
        self.name = name

    def encode(self, text):
        if isinstance(text, list):
            return np.array([[float(len(t)), 0.5] for t in text])
        return np.array([float(len(text)), 0.5])


@pytest.fixture
def fake_model(monkeypatch):
    FakeSentenceTransformer.loads = 0
    monkeypatch.setattr(embeddings, "SentenceTransformer", FakeSentenceTransformer)
    monkeypatch.setattr(embeddings, "_model", None)


def test_the_model_loads_once_per_process(fake_model):
    first = embeddings.get_embedding_model()
    second = embeddings.get_embedding_model()

    assert first is second
    assert FakeSentenceTransformer.loads == 1
    assert first.name == "all-MiniLM-L6-v2"  # must match the model baked into the Docker image


def test_embeddings_come_back_as_plain_lists_qdrant_can_store(fake_model):
    vector = embeddings.embed_text("ramen")
    batch = embeddings.embed_batch(["a", "bb"])

    assert vector == [5.0, 0.5] and type(vector) is list and type(vector[0]) is float
    assert batch == [[1.0, 0.5], [2.0, 0.5]] and all(type(v) is list for v in batch)
    assert FakeSentenceTransformer.loads == 1


# ---------------------------------------------------------------------------
# AgentStreamer
# ---------------------------------------------------------------------------


@pytest.fixture
def published(monkeypatch):
    """Records what would be published to Redis as (kind, channel, payload)."""
    events = []

    async def token(channel, text):
        events.append(("token", channel, text))

    async def thought(channel, text):
        events.append(("thought", channel, text))

    async def event(channel, kind, payload):
        events.append((kind, channel, payload))

    monkeypatch.setattr(streamer_module, "publish_token", token)
    monkeypatch.setattr(streamer_module, "publish_thought", thought)
    monkeypatch.setattr(streamer_module, "publish_event", event)
    return events


async def test_tokens_thoughts_and_done_go_to_the_turns_channel(published):
    streamer = AgentStreamer("chat:t:u")

    await streamer.stream_token("Hel")
    await streamer.stream_thought("Looking up places")
    await streamer.finish()

    assert published == [
        ("token", "chat:t:u", "Hel"),
        ("thought", "chat:t:u", "Looking up places"),
        ("done", "chat:t:u", ""),
    ]


async def test_system_errors_can_be_hidden_from_the_reasoning_panel(published):
    await AgentStreamer("c").stream_system_error("Validation failed")
    await AgentStreamer("c", hide_system_thoughts=True).stream_system_error("Validation failed")

    assert published == [("thought", "c", "\n> [System] Validation failed\n")]


async def test_tool_start_and_short_results_are_shown_in_full(published):
    streamer = AgentStreamer("c")

    await streamer.stream_tool_start("search_places", {"q": "ramen"})
    await streamer.stream_tool_result("search_places", "x" * 100)

    assert published[0] == ("thought", "c", "\n\n> Executing action: search_places...\n")
    assert published[1] == ("thought", "c", f"> Action search_places SUCCESS: {'x' * 100}\n")


async def test_long_tool_results_are_cut_to_100_characters(published):
    await AgentStreamer("c").stream_tool_result("search_places", "y" * 101, status="ERROR")

    shown = published[0][2].removeprefix("> Action search_places ERROR: ").removesuffix("\n")
    assert shown == "y" * 97 + "..." and len(shown) == 100


async def test_a_draft_update_is_sent_as_a_one_item_json_array(published):
    await AgentStreamer("c").stream_draft_update({"type": "ADD_STOP", "dayNumber": 2})

    assert published == [("draft_update", "c", '[{"type": "ADD_STOP", "dayNumber": 2}]')]
