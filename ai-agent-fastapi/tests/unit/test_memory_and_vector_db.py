"""
Unit tests for ``memory_manager``, ``vector_db.py`` (using real in-memory Qdrant),
and ``extractor.py`` (Phase 3 of Task 002).
"""

import time
import pytest
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage

import src.agent.graph as graph_module
from src.agent.graph import memory_manager
from src.memory.extractor import extract_from_messages
from src.memory.vector_db import get_all_facts, search_memories, upsert_fact
from src.schemas.memory import ExtractedFact, ExtractedFacts, FactCategory, PermanenceLevel
from tests.conftest import ScriptedToolChatModel, patch_all_get_llm


async def test_memory_manager_ignores_system_prompt_and_never_orphans_tool_calls(
    monkeypatch: pytest.MonkeyPatch, noop_telemetry
):
    """
    Bug #10 Prove-It test:
    1) A long SystemMessage (> 16k chars) must NOT trigger eviction when conversational turns are short.
    2) Eviction must NEVER drop an AIMessage(tool_calls) without also dropping its paired ToolMessages.
    """
    delayed_calls: list[tuple[list[str], str, str]] = []
    monkeypatch.setattr(
        graph_module.process_evicted_memory,
        "delay",
        lambda texts, user_id, trip_id: delayed_calls.append((texts, user_id, trip_id)),
    )

    fake_llm = ScriptedToolChatModel(
        messages=iter([AIMessage(content="Summarized earlier search.")]),
    )
    patch_all_get_llm(monkeypatch, lambda **_kwargs: fake_llm)

    # 1. System prompt is 17,000 chars (~4250 tokens), but conversation is 20 chars -> NO eviction!
    short_conv_state = {
        "messages": [
            SystemMessage(id="sys_1", content="S" * 17000),
            HumanMessage(id="h_1", content="Hi"),
            AIMessage(id="a_1", content="Hello!"),
        ],
        "running_summary": "",
    }
    res_no_evict = await memory_manager(short_conv_state, {"configurable": {"thread_id": "t1", "user_id": "u1"}})
    assert res_no_evict == {"messages": []}

    # 2. Force eviction right around an AIMessage(tool_calls) + ToolMessage pair
    messages = [
        SystemMessage(id="sys_1", content="System rules"),
        HumanMessage(id="h_1", content="Search Tokyo " * 200),
        AIMessage(id="ai_call", content="", tool_calls=[{"id": "tc_1", "name": "search_web", "args": {"q": "ramen"}}]),
        ToolMessage(id="tm_1", content="Result " * 400, tool_call_id="tc_1", name="search_web"),
        HumanMessage(id="h_2", content="Pick one " * 1200),
        AIMessage(id="a_2", content="Here is the ramen shop " * 300),
    ]
    res_evict = await memory_manager(
        {"messages": messages, "running_summary": "Planning Tokyo"},
        {"configurable": {"thread_id": "t1", "user_id": "u1"}},
    )

    dropped_ids = {cmd.id for cmd in res_evict["messages"]}
    assert "sys_1" not in dropped_ids
    # If ai_call is dropped (or vice versa), its paired tm_1 MUST match so no orphan ToolMessage remains!
    if "ai_call" in dropped_ids:
        assert "tm_1" in dropped_ids
    else:
        assert "tm_1" not in dropped_ids
    assert len(dropped_ids) >= 1
    assert len(delayed_calls) == 1


def test_upsert_fact_preserves_distinct_topics_in_same_category(memory_qdrant_client):
    """Bug #8 Prove-It test: multiple DIETARY facts with different topics must NOT overwrite each other."""
    vec_peanut = [0.9] + [0.0] * 383
    vec_vegan = [0.0, 0.9] + [0.0] * 382

    peanut = ExtractedFact(
        category=FactCategory.DIETARY,
        topic="Peanut Allergy",
        sentiment="NEGATIVE",
        permanence=PermanenceLevel.PERMANENT,
        raw_quote="I am severely allergic to peanuts.",
    )
    vegan = ExtractedFact(
        category=FactCategory.DIETARY,
        topic="Vegan",
        sentiment="POSITIVE",
        permanence=PermanenceLevel.PERMANENT,
        raw_quote="I follow a strict vegan diet.",
    )

    upsert_fact(peanut, user_id="user_1", trip_id="trip_A", vector=vec_peanut)
    upsert_fact(vegan, user_id="user_1", trip_id="trip_A", vector=vec_vegan)

    # Upserting same topic with updated phrasing should overwrite idempotently without creating a 3rd point
    peanut_updated = ExtractedFact(
        category=FactCategory.DIETARY,
        topic="peanut allergy",
        sentiment="CRITICAL",
        permanence=PermanenceLevel.PERMANENT,
        raw_quote="No peanut oil either.",
    )
    upsert_fact(peanut_updated, user_id="user_1", trip_id="trip_A", vector=vec_peanut)

    facts = get_all_facts("user_1")
    topics = {f["topic"].lower(): f for f in facts}
    assert len(facts) == 2
    assert set(topics.keys()) == {"peanut allergy", "vegan"}
    assert topics["peanut allergy"]["raw_quote"] == "No peanut oil either."


def test_search_memories_isolates_temporary_facts_by_trip_and_respects_time_range(memory_qdrant_client):
    """Bug #9 Prove-It test: TEMPORARY facts on trip_A must NOT leak into trip_B queries."""
    vec_base = [0.8] + [0.1] * 383
    now = time.time()

    temp_tokyo = ExtractedFact(
        category=FactCategory.BUDGET,
        topic="Daily meal cap",
        sentiment="STRICT",
        permanence=PermanenceLevel.TEMPORARY,
        timestamp=now,
        raw_quote="Keep Tokyo meals under $15.",
    )
    perm_vegan = ExtractedFact(
        category=FactCategory.DIETARY,
        topic="Vegetarian",
        sentiment="POSITIVE",
        permanence=PermanenceLevel.PERMANENT,
        timestamp=now,
        raw_quote="I am vegetarian.",
    )
    old_pref = ExtractedFact(
        category=FactCategory.PACE,
        topic="Slow pace",
        sentiment="POSITIVE",
        permanence=PermanenceLevel.PERMANENT,
        timestamp=now - (30 * 86400),
        raw_quote="Prefer relaxed mornings.",
    )

    upsert_fact(temp_tokyo, user_id="user_1", trip_id="trip_A", vector=vec_base)
    upsert_fact(perm_vegan, user_id="user_1", trip_id="trip_A", vector=vec_base)
    upsert_fact(old_pref, user_id="user_1", trip_id="trip_A", vector=vec_base)

    # Querying while planning trip_B must exclude TEMPORARY trip_A budget fact!
    paris_results = search_memories(vec_base, user_id="user_1", trip_id="trip_B", limit=10)
    paris_quotes = {r["raw_quote"] for r in paris_results}
    assert "I am vegetarian." in paris_quotes
    assert "Keep Tokyo meals under $15." not in paris_quotes

    # Querying within trip_A includes BOTH PERMANENT and trip_A's TEMPORARY facts
    tokyo_results = search_memories(vec_base, user_id="user_1", trip_id="trip_A", limit=10, time_range_days=7)
    tokyo_quotes = {r["raw_quote"] for r in tokyo_results}
    assert "Keep Tokyo meals under $15." in tokyo_quotes
    assert "I am vegetarian." in tokyo_quotes
    assert "Prefer relaxed mornings." not in tokyo_quotes


def test_extract_from_messages_handles_empty_and_structured_facts(monkeypatch: pytest.MonkeyPatch):
    assert extract_from_messages([]) == []

    expected = ExtractedFact(
        category=FactCategory.BUDGET,
        topic="Hostels",
        sentiment="POSITIVE",
        permanence=PermanenceLevel.TEMPORARY,
        raw_quote="Let's stay in hostels to save cash.",
    )
    fake_llm = ScriptedToolChatModel(
        messages=iter([]),
        structured_outputs=iter([ExtractedFacts(facts=[expected])]),
    )
    patch_all_get_llm(monkeypatch, lambda **_kwargs: fake_llm)

    facts = extract_from_messages(["Let's stay in hostels to save cash."], current_facts=[])
    assert len(facts) == 1
    assert facts[0].topic == "Hostels"
