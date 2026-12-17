"""
The executor keeps its own copy of the itinerary draft in sync by replaying the results of the draft
tools it just called. These tests feed it the real tools' output, so a change to what a tool returns
and a change to how the executor reads it cannot drift apart unnoticed.
"""

import pytest
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage

import src.agent.nodes.llm_node as llm_node
from src.agent.nodes.llm_node import call_executor
from src.agent.tools.draft import (
    draft_add_day,
    draft_add_stop,
    draft_move_stop,
    draft_remove_day,
    draft_remove_stop,
    draft_restore_stop,
    draft_swap_days,
    draft_update_stop,
)


class CapturingLlm:
    """Records the prompt the executor sends and answers with a plain message."""

    def __init__(self):
        self.prompt: list = []

    def bind_tools(self, _tools):
        return self

    async def ainvoke(self, messages, _config=None):
        self.prompt = messages
        return AIMessage(content="Done.")


@pytest.fixture
def llm(monkeypatch: pytest.MonkeyPatch) -> CapturingLlm:
    fake = CapturingLlm()
    monkeypatch.setattr(llm_node, "get_llm", lambda **_kwargs: fake)
    return fake


def _result(tool, args: dict) -> ToolMessage:
    """What LangGraph appends after running a tool: the tool's real output as a ToolMessage."""
    return ToolMessage(content=tool.invoke(args), name=tool.name, tool_call_id=f"call-{tool.name}")


def _stop(place_id: str, name: str, arrival: str = "", departure: str = "") -> dict:
    return {"googlePlaceId": place_id, "locationName": name, "arrivalTime": arrival, "departureTime": departure}


def _days(result: dict) -> dict[int, dict]:
    return {d["dayNumber"]: d for d in result["itinerary_draft"]["days"]}


async def test_the_executor_applies_every_draft_change_it_just_made(llm):
    draft = {"days": [{"dayNumber": 1, "stops": [_stop("A", "Fushimi Inari", "08:00", "10:00"), _stop("B", "Nishiki Market")]}]}
    messages = [
        HumanMessage(content="Plan three days in Kyoto"),
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_add_day", "args": {}}]),
        _result(draft_add_day, {"day_number": 3, "scheduled_date": "2027-04-03"}),
        _result(draft_add_stop, {
            "day_number": 3, "google_place_id": "C", "name": "Tea House", "stop_type": "RESTAURANT",
            "arrival_time": "15:00", "departure_time": "16:00",
        }),
        _result(draft_update_stop, {"google_place_id": "A", "day_number": 1, "arrival_time": "09:00"}),
        _result(draft_move_stop, {"google_place_id": "B", "old_day_number": 1, "new_day_number": 3, "new_visit_order": 0}),
    ]

    result = await call_executor({"messages": messages, "itinerary_draft": draft}, {"configurable": {}})
    days = _days(result)

    # Adding day 3 also fills the gap with an empty day 2
    assert sorted(days) == [1, 2, 3]
    assert days[2]["stops"] == []
    assert days[3]["scheduledDate"] == "2027-04-03"
    # Only the arrival changed; the departure the user set is kept
    assert days[1]["stops"] == [_stop("A", "Fushimi Inari", "09:00", "10:00")]
    # The moved stop lands at the requested position, ahead of the new one
    assert [s["googlePlaceId"] for s in days[3]["stops"]] == ["B", "C"]
    tea_house = days[3]["stops"][1]
    assert (tea_house["locationName"], tea_house["category"], tea_house["arrivalTime"]) == ("Tea House", "RESTAURANT", "15:00")
    assert result["validation_error"] == ""


async def test_adding_a_stop_to_a_day_that_does_not_exist_yet_creates_the_days_up_to_it(llm):
    messages = [
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_add_stop", "args": {}}]),
        _result(draft_add_stop, {"day_number": 2, "google_place_id": "C", "name": "Kinkaku-ji", "stop_type": "ATTRACTION"}),
    ]

    result = await call_executor({"messages": messages, "itinerary_draft": None}, {"configurable": {}})

    assert [(d["dayNumber"], len(d["stops"])) for d in result["itinerary_draft"]["days"]] == [(1, 0), (2, 1)]


async def test_a_move_without_a_position_appends_to_the_end_of_the_target_day(llm):
    draft = {"days": [{"dayNumber": 1, "stops": [_stop("A", "Gion")]}, {"dayNumber": 2, "stops": [_stop("B", "Arashiyama")]}]}
    messages = [
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_move_stop", "args": {}}]),
        _result(draft_move_stop, {"google_place_id": "A", "old_day_number": 1, "new_day_number": 2}),
    ]

    days = _days(await call_executor({"messages": messages, "itinerary_draft": draft}, {"configurable": {}}))

    assert days[1]["stops"] == []
    assert [s["googlePlaceId"] for s in days[2]["stops"]] == ["B", "A"]


async def test_swapping_days_exchanges_their_numbers_and_keeps_each_days_stops(llm):
    draft = {"days": [{"dayNumber": 1, "stops": [_stop("A", "Gion")]}, {"dayNumber": 2, "stops": [_stop("B", "Arashiyama")]}]}
    messages = [
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_swap_days", "args": {}}]),
        _result(draft_swap_days, {"day_a": 1, "day_b": 2}),
    ]

    days = _days(await call_executor({"messages": messages, "itinerary_draft": draft}, {"configurable": {}}))

    assert days[1]["stops"][0]["googlePlaceId"] == "B"
    assert days[2]["stops"][0]["googlePlaceId"] == "A"


async def test_only_results_since_the_executors_last_message_are_replayed_and_failed_calls_are_skipped(llm):
    draft = {
        "days": [
            {"dayNumber": 1, "stops": [_stop("A", "Gion"), _stop("B", "Pontocho")]},
            {"dayNumber": 2, "stops": [_stop("C", "Arashiyama", "09:00")]},
            {"dayNumber": 3, "stops": []},
        ]
    }
    messages = [
        # Already applied in an earlier step: replaying it would add Kinkaku-ji twice
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_add_stop", "args": {}}]),
        _result(draft_add_stop, {"day_number": 1, "google_place_id": "K", "name": "Kinkaku-ji", "stop_type": "ATTRACTION"}),
        AIMessage(content="", tool_calls=[{"id": "y", "name": "draft_remove_stop", "args": {}}]),
        _result(draft_remove_stop, {"google_place_id": "A", "day_number": 1}),
        _result(draft_remove_day, {"day_number": 3}),
        # The tool's error boundary answered instead of the tool: nothing to apply
        ToolMessage(content="[System] Validation Error in draft_update_stop: day_number missing.", name="draft_update_stop", tool_call_id="z"),
        # Only draft tools change the draft
        ToolMessage(content='{"action": "remove", "day_number": 2, "google_place_id": "C"}', name="search_web", tool_call_id="w"),
    ]

    days = _days(await call_executor({"messages": messages, "itinerary_draft": draft}, {"configurable": {}}))

    assert sorted(days) == [1, 2]
    assert [s["googlePlaceId"] for s in days[1]["stops"]] == ["B"]
    assert [s["googlePlaceId"] for s in days[2]["stops"]] == ["C"]


async def test_restoring_a_ghosted_stop_clears_its_deleted_flag(llm):
    ghost = {**_stop("A", "Gion"), "isDraftDeleted": True}
    messages = [
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_restore_stop", "args": {}}]),
        _result(draft_restore_stop, {"google_place_id": "A", "day_number": 1}),
    ]

    days = _days(await call_executor({"messages": messages, "itinerary_draft": {"days": [{"dayNumber": 1, "stops": [ghost]}]}}, {"configurable": {}}))

    assert days[1]["stops"][0]["isDraftDeleted"] is False


async def test_the_prompt_ends_with_the_draft_plan_memories_and_any_errors_to_fix(llm):
    state = {
        "messages": [SystemMessage(content="RAG block"), HumanMessage(content="Make day 2 relaxed")],
        "itinerary_draft": {"days": [{"dayNumber": 1, "stops": [_stop("A", "Gion")]}]},
        "plan": ["Find a quiet garden", "Add it to day 2"],
        "rag_context": "Vegetarian",
        "running_summary": "User flies in on April 1",
        "critic_feedback": "Day 2 has 9 stops",
        "validation_error": "arrival_time must be HH:mm",
    }

    result = await call_executor(state, {"configurable": {}})

    first, *history, last = llm.prompt
    assert isinstance(first, SystemMessage) and "Executor" in first.content
    # Gemini rejects extra system messages, so older ones are dropped from the history
    assert history == [HumanMessage(content="Make day 2 relaxed")]
    # The working context goes last, where the model pays most attention
    assert isinstance(last, HumanMessage)
    for expected in ["Vegetarian", "User flies in on April 1", '"googlePlaceId": "A"', "1. Find a quiet garden",
                     "2. Add it to day 2", "Day 2 has 9 stops", "arrival_time must be HH:mm"]:
        assert expected in last.content
    assert result["messages"] == [AIMessage(content="Done.")]
    assert result["validation_error"] == ""


async def test_notes_and_cost_the_executor_writes_are_kept_and_empty_fields_change_nothing(llm):
    draft = {"days": [{"dayNumber": 1, "stops": [{**_stop("A", "Gion", "18:00", "19:00"), "userNotes": "Bring cash", "estimatedCost": 20.0}]}]}
    messages = [
        AIMessage(content="", tool_calls=[{"id": "x", "name": "draft_add_stop", "args": {}}]),
        _result(draft_add_stop, {
            "day_number": 1, "google_place_id": "B", "name": "Kaiseki dinner", "stop_type": "RESTAURANT",
            "user_notes": "Book a week ahead", "estimated_cost": "120.50",
        }),
        # The tool sends "" for every field it was not asked to change
        _result(draft_update_stop, {"google_place_id": "A", "day_number": 1, "estimated_cost": "35"}),
        _result(draft_update_stop, {"google_place_id": "B", "day_number": 1, "user_notes": "Vegetarian menu"}),
    ]

    stops = {s["googlePlaceId"]: s for s in _days(
        await call_executor({"messages": messages, "itinerary_draft": draft}, {"configurable": {}})
    )[1]["stops"]}

    assert (stops["A"]["userNotes"], stops["A"]["estimatedCost"], stops["A"]["arrivalTime"]) == ("Bring cash", 35.0, "18:00")
    assert (stops["B"]["userNotes"], stops["B"]["estimatedCost"]) == ("Vegetarian menu", 120.5)
