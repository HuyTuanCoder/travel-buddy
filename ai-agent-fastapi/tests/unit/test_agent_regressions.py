"""
Regression tests for Bugs #15-#19: validator partial-failure routing, stale checkpointed draft,
event-loop blocking nodes, summarizer tool-output truncation, and extractor model drift.
"""

import asyncio
import time

import pytest
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage
from langgraph.checkpoint.memory import InMemorySaver
from pydantic import Field

import src.agent.graph as graph_module
import src.agent.nodes.rag_injector as rag_injector
import src.memory.extractor as extractor
from src.agent.graph import build_graph, memory_manager, router_from_validator
from src.agent.nodes.critic import CriticEvaluation, evaluate_itinerary
from src.agent.nodes.planner import PlanChecklist, plan_itinerary
from src.agent.nodes.router import IntentClassification
from src.agent.utils import get_conversational_transcript
from src.schemas.memory import ExtractedFacts
from src.workers.itinerary_tasks import _build_graph_inputs
from tests.conftest import ScriptedToolChatModel, patch_all_get_llm


def _mute_rag(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(rag_injector, "embed_text", lambda _t: [0.1] * 384)
    monkeypatch.setattr(rag_injector, "search_memories", lambda *_a, **_k: [])


def _normal_turn_outputs() -> list:
    return [
        IntentClassification(intent="TRAVEL_PLANNING", reasoning="x"),
        PlanChecklist(steps=["reply"]),
        CriticEvaluation(is_valid=True, feedback=""),
    ]


# --- Bug #15: validator partial failure ---------------------------------------------------------

def test_router_from_validator_scans_back_to_unanswered_tool_calls():
    calls = [{"id": "bad", "name": "draft_add_stop", "args": {}}, {"id": "good", "name": "draft_add_day", "args": {}}]
    ai = AIMessage(content="", tool_calls=calls)
    err = ToolMessage(content="Error: x", tool_call_id="bad", name="draft_add_stop")
    ok = ToolMessage(content="{}", tool_call_id="good", name="draft_add_day")

    assert router_from_validator({"messages": [ai, err]}) == "auto_tools"        # 'good' still pending
    assert router_from_validator({"messages": [ai, err, ok]}) == "executor"      # everything answered
    assert router_from_validator({"messages": [AIMessage(content="no tools")]}) == "executor"


async def test_partial_validation_failure_executes_only_the_valid_call(monkeypatch, noop_telemetry):
    _mute_rag(monkeypatch)
    llm = ScriptedToolChatModel(
        messages=iter([
            AIMessage(content="", tool_calls=[
                {"id": "call_bad", "name": "draft_add_stop", "args": {
                    "day_number": 1, "google_place_id": "p1", "name": "Bad", "stop_type": "ATTRACTION",
                    "arrival_time": "14:00", "departure_time": "12:00"}},
                {"id": "call_good", "name": "draft_add_day", "args": {"day_number": 2}},
            ]),
            AIMessage(content="Added Day 2; please fix the time on Bad."),
            AIMessage(content="Done."),
        ]),
        structured_outputs=iter(_normal_turn_outputs()),
    )
    patch_all_get_llm(monkeypatch, lambda **_k: llm)

    visited: list[str] = []
    graph = build_graph()
    async for chunk in graph.astream(
        {"messages": [HumanMessage(content="Add day 2 and a stop")]},
        config={"configurable": {"thread_id": "t", "user_id": "u"}},
        stream_mode="updates",
    ):
        visited.extend(chunk.keys())
        if "auto_tools" in chunk:
            auto_tools_messages = chunk["auto_tools"]["messages"]

    assert visited[3:6] == ["executor", "validator", "auto_tools"]
    # auto_tools produced exactly one ToolMessage: the valid call. The rejected call was NOT re-executed.
    assert [m.tool_call_id for m in auto_tools_messages] == ["call_good"]
    assert '"action": "add_day"' in auto_tools_messages[0].content


# --- Bug #16: stale checkpointed draft ----------------------------------------------------------

def test_build_graph_inputs_always_overwrites_draft_state():
    wrapped = _build_graph_inputs("hi", {"itinerary": {"days": [1]}, "metadata": {"s1": {"isUserModified": True}}})
    assert wrapped["itinerary_draft"] == {"days": [1]}
    assert wrapped["user_modifications"] == {"s1": {"isUserModified": True}}

    raw = _build_graph_inputs("hi", {"days": []})
    assert raw["itinerary_draft"] == {"days": []} and raw["user_modifications"] == {}

    absent = _build_graph_inputs("hi", None)  # frontend outside draft mode
    assert absent["itinerary_draft"] == {} and absent["user_modifications"] == {}

    empty_wrapped = _build_graph_inputs("hi", {"itinerary": None, "metadata": None})
    assert empty_wrapped["itinerary_draft"] == {} and empty_wrapped["user_modifications"] == {}


class _RecordingModel(ScriptedToolChatModel):
    seen: list = Field(default_factory=list)

    async def ainvoke(self, input, config=None, **kw):
        self.seen.append(input)
        return await super().ainvoke(input, config, **kw)


async def test_draft_from_previous_turn_does_not_reach_next_turn(monkeypatch, noop_telemetry):
    _mute_rag(monkeypatch)
    llm = _RecordingModel(
        messages=iter([AIMessage(content="e1"), AIMessage(content="s1"), AIMessage(content="e2"), AIMessage(content="s2")]),
        structured_outputs=iter(_normal_turn_outputs() + _normal_turn_outputs()),
    )
    patch_all_get_llm(monkeypatch, lambda **_k: llm)

    graph = build_graph(InMemorySaver())
    cfg = {"configurable": {"thread_id": "trip-1", "user_id": "u"}}
    draft = {"days": [{"dayNumber": 1, "stops": [{"googlePlaceId": "X", "locationName": "Kinkaku-ji"}]}]}

    await graph.ainvoke(_build_graph_inputs("turn 1", {"itinerary": draft, "metadata": {}}), cfg)
    seen_before_turn_2 = len(llm.seen)
    await graph.ainvoke(_build_graph_inputs("turn 2", None), cfg)

    state = (await graph.aget_state(cfg)).values
    assert "Kinkaku-ji" not in str(state["itinerary_draft"])
    assert "Kinkaku-ji" not in str(llm.seen[seen_before_turn_2:])  # executor/speaker prompts of turn 2


# --- Bug #17: sync LLM calls inside async nodes -------------------------------------------------

_BLOCK_SECONDS = 0.3


class _BlockingRunnable:
    def __init__(self, result):
        self.result = result

    def invoke(self, *_a, **_k):
        time.sleep(_BLOCK_SECONDS)  # a real network call blocks the thread exactly like this
        return self.result

    async def ainvoke(self, *_a, **_k):
        await asyncio.sleep(_BLOCK_SECONDS)
        return self.result


class _BlockingLLM:
    def __init__(self, result):
        self.result = result

    def with_structured_output(self, _schema):
        return _BlockingRunnable(self.result)


async def _max_event_loop_stall(coro) -> float:
    gaps: list[float] = []
    stop = False

    async def ticker():
        last = time.perf_counter()
        while not stop:
            await asyncio.sleep(0.01)
            now = time.perf_counter()
            gaps.append(now - last)
            last = now

    task = asyncio.create_task(ticker())
    await asyncio.sleep(0.05)
    await coro
    stop = True
    await task
    return max(gaps)


async def test_planner_and_critic_do_not_block_the_event_loop(monkeypatch, noop_telemetry):
    patch_all_get_llm(monkeypatch, lambda **_k: _BlockingLLM(PlanChecklist(steps=["a"])))
    planner_stall = await _max_event_loop_stall(
        plan_itinerary({"messages": [HumanMessage(content="hi")]}, {"configurable": {}})
    )

    patch_all_get_llm(monkeypatch, lambda **_k: _BlockingLLM(CriticEvaluation(is_valid=True, feedback="")))
    critic_stall = await _max_event_loop_stall(
        evaluate_itinerary({"retry_count": 0, "messages": [AIMessage(content="x")]}, {"configurable": {}})
    )

    assert planner_stall < 0.1 and critic_stall < 0.1


# --- Bug #18: summarizer loses tool facts -------------------------------------------------------

_TOOL_FACT = "Orsay: opens 8 AM, ticket 17 Euros"
_TOOL_TEXT = "Search Results: " + ("filler " * 20) + _TOOL_FACT  # the fact starts well past char 100


def test_transcript_tool_preview_budget_is_configurable_and_defaults_to_100():
    msgs = [
        AIMessage(content="", tool_calls=[{"id": "1", "name": "search_web", "args": {}}]),
        ToolMessage(content=_TOOL_TEXT, tool_call_id="1", name="search_web"),
    ]
    assert "17 Euros" not in get_conversational_transcript(msgs)                         # Planner/Critic stay terse
    assert "17 Euros" in get_conversational_transcript(msgs, tool_preview_chars=1500)    # summarizer keeps facts


async def test_memory_manager_summarizer_receives_full_tool_facts(monkeypatch, noop_telemetry):
    prompts: list[str] = []

    class _Recorder:
        async def ainvoke(self, prompt, *_a, **_k):
            prompts.append(prompt)
            return AIMessage(content="summary")

    import src.core.config as core_config

    monkeypatch.setattr(core_config, "get_llm", lambda **_k: _Recorder())
    monkeypatch.setattr(graph_module.process_evicted_memory, "delay", lambda *a, **k: None)

    messages = [
        SystemMessage(id="s", content="sys"),
        HumanMessage(id="h1", content="x" * 8000),
        AIMessage(id="a1", content="", tool_calls=[{"id": "t1", "name": "search_web", "args": {}}]),
        ToolMessage(id="tm1", content=_TOOL_TEXT, tool_call_id="t1", name="search_web"),
        HumanMessage(id="h2", content="y" * 16000),
        AIMessage(id="a2", content="z" * 400),
    ]
    result = await memory_manager(
        {"messages": messages, "running_summary": ""}, {"configurable": {"thread_id": "t", "user_id": "u"}}
    )

    assert "tm1" in {m.id for m in result["messages"]}  # the tool message really was evicted
    assert "17 Euros" in prompts[0]


# --- Bug #19: extractor model drift -------------------------------------------------------------

def test_extractor_uses_the_project_default_model(monkeypatch):
    requested: dict = {}

    def _fake_get_llm(**kwargs):
        requested.update(kwargs)
        return ScriptedToolChatModel(messages=iter([]), structured_outputs=iter([ExtractedFacts(facts=[])]))

    monkeypatch.setattr(extractor, "get_llm", _fake_get_llm)
    extractor.extract_from_messages(["I am vegan"])

    assert "model_name" not in requested  # defers to get_llm's default (gemini-2.5-flash)


def test_draft_add_stop_only_accepts_stop_types_the_itinerary_service_can_save():
    """An UNKNOWN stop reached the browser draft and then made the whole trip impossible to save."""
    from pydantic import ValidationError

    from src.agent.tools.draft import DraftAddStopArgs

    args = {"day_number": 1, "google_place_id": "p1", "name": "Somewhere"}
    for stop_type in ("ATTRACTION", "RESTAURANT", "LODGING", "TRANSIT"):
        assert DraftAddStopArgs(**args, stop_type=stop_type).stop_type == stop_type
    with pytest.raises(ValidationError):
        DraftAddStopArgs(**args, stop_type="UNKNOWN")
