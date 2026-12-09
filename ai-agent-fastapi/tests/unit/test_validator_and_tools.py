"""
Unit tests for ``validator.py``, ``llm_node.py`` draft-state mutations, and graph routing
functions (Phase 1 of Task 002).
"""

import json
import pytest
from langchain_core.messages import AIMessage, HumanMessage, ToolMessage

from src.agent.graph import (
    route_after_auto_tools,
    route_from_critic,
    route_from_executor,
    router_from_validator,
)
from src.agent.nodes.llm_node import call_executor
from src.agent.nodes.validator import _check_time_overlap, validate_tool_call
from tests.conftest import ScriptedToolChatModel, patch_all_get_llm


def _sample_draft() -> dict:
    return {
        "days": [
            {
                "dayNumber": 1,
                "stops": [
                    {
                        "googlePlaceId": "ChIJ-A",
                        "locationName": "Fushimi Inari",
                        "arrivalTime": "10:00",
                        "departureTime": "12:00",
                    },
                    {
                        "googlePlaceId": "ChIJ-ghost",
                        "locationName": "Closed Cafe",
                        "arrivalTime": "14:00",
                        "departureTime": "15:00",
                        "isDraftDeleted": True,
                    },
                ],
            },
            {
                "dayNumber": 2,
                "isDraftDeleted": True,
                "stops": [
                    {
                        "googlePlaceId": "ChIJ-C",
                        "locationName": "Arashiyama",
                        "arrivalTime": "09:00",
                        "departureTime": "11:00",
                    }
                ],
            },
        ]
    }


def test_draft_update_stop_does_not_overlap_with_itself_and_catches_other_stops():
    """Bug #7 Prove-It test: updating Stop A's own window must pass; overlapping Stop C fails."""
    draft = {
        "days": [
            {
                "dayNumber": 1,
                "stops": [
                    {
                        "googlePlaceId": "ChIJ-A",
                        "locationName": "Fushimi Inari",
                        "arrivalTime": "10:00",
                        "departureTime": "12:00",
                    },
                    {
                        "googlePlaceId": "ChIJ-B",
                        "locationName": "Nishiki Market",
                        "arrivalTime": "13:00",
                        "departureTime": "14:30",
                    },
                ],
            }
        ]
    }

    # Same place ID moving from 10:00-12:00 to 10:30-12:30 must NOT collide with itself
    self_update_state = {
        "itinerary_draft": draft,
        "messages": [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "id": "call_self",
                        "name": "draft_update_stop",
                        "args": {
                            "google_place_id": "ChIJ-A",
                            "day_number": 1,
                            "arrival_time": "10:30",
                            "departure_time": "12:30",
                        },
                    }
                ],
            )
        ],
    }
    res_self = validate_tool_call(self_update_state)
    assert res_self == {"validation_error": ""}

    # Same place ID shifted into ChIJ-B (13:00-14:30) MUST trigger an overlap error
    other_overlap_state = {
        "itinerary_draft": draft,
        "messages": [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "id": "call_other",
                        "name": "draft_update_stop",
                        "args": {
                            "google_place_id": "ChIJ-A",
                            "day_number": 1,
                            "arrival_time": "12:30",
                            "departure_time": "13:30",
                        },
                    }
                ],
            )
        ],
    }
    res_other = validate_tool_call(other_overlap_state)
    assert res_other["validation_error"] == "Partial tool failure."
    assert "Time overlap detected" in res_other["messages"][0].content


@pytest.mark.parametrize(
    ("arr", "dep", "expected_error_substr"),
    [
        ("12:00", "13:00", ""),          # Touching boundary right after 10:00-12:00 is allowed
        ("08:00", "10:00", ""),          # Touching boundary right before 10:00-12:00 is allowed
        ("11:59", "13:00", "overlap"),   # 1-minute overlap must fail
        ("12:00", "12:00", "strictly before"),
        ("14:00", "12:00", "strictly before"),
    ],
)
def test_validate_tool_call_time_boundaries_and_schema_errors(arr: str, dep: str, expected_error_substr: str):
    """Boundary matrix killing < vs <= interval mutants and checking arrival < departure."""
    state = {
        "itinerary_draft": _sample_draft(),
        "messages": [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "id": "call_add",
                        "name": "draft_add_stop",
                        "args": {
                            "day_number": 1,
                            "google_place_id": "ChIJ-NEW",
                            "name": "Kiyomizu",
                            "stop_type": "ATTRACTION",
                            "arrival_time": arr,
                            "departure_time": dep,
                        },
                    }
                ],
            )
        ],
    }
    res = validate_tool_call(state)
    if expected_error_substr:
        assert res["validation_error"] == "Partial tool failure."
        assert expected_error_substr.lower() in res["messages"][0].content.lower()
    else:
        assert res == {"validation_error": ""}


def test_validate_tool_call_handles_edge_inputs():
    """Cover non-dict draft, missing target day, missing stop times, empty tool calls, and invalid JSON."""
    assert _check_time_overlap(None, 1, "10:00", "11:00") == ""
    assert _check_time_overlap({"days": []}, 1, "", "11:00") == ""
    assert _check_time_overlap({"days": [{"dayNumber": 1, "stops": [{"googlePlaceId": "x"}]}]}, 1, "10:00", "11:00") == ""
    assert _check_time_overlap({"days": [{"dayNumber": 1, "stops": []}]}, 9, "10:00", "11:00") == ""

    assert validate_tool_call({"messages": [AIMessage(content="done")]}) == {"validation_error": ""}

    bad_schema_state = {
        "itinerary_draft": _sample_draft(),
        "messages": [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "id": "call_bad_schema",
                        "name": "draft_add_stop",
                        "args": {"day_number": "not-an-int"},
                    }
                ],
            )
        ],
    }
    res = validate_tool_call(bad_schema_state)
    assert "Invalid JSON arguments" in res["messages"][0].content


def test_graph_routers_partial_failure_reflection_and_critic():
    """Verify router_from_validator, route_from_executor, route_from_critic, route_after_auto_tools."""
    assert route_from_executor({"messages": [AIMessage(content="", tool_calls=[{"id": "1", "name": "t", "args": {}}])]}) == "validator"
    assert route_from_executor({"messages": [AIMessage(content="summary")]}) == "critic"

    # Partial failure leaves valid tool calls on the last message when tool_calls present,
    # or bounces back to executor when last message is a ToolMessage error.
    assert router_from_validator({"messages": [AIMessage(content="", tool_calls=[{"id": "1", "name": "t", "args": {}}])]}) == "auto_tools"
    assert router_from_validator({"messages": [ToolMessage(content="Error: bad", tool_call_id="1", name="t")]}) == "executor"

    assert route_from_critic({"critic_feedback": "Museum closed at 3 AM"}) == "executor"
    assert route_from_critic({"critic_feedback": ""}) == "speaker"

    assert route_after_auto_tools({"messages": []}) == "executor"
    assert route_after_auto_tools({"messages": [ToolMessage(content="", tool_call_id="1", name="search_web")]}) == "reflection"
    assert route_after_auto_tools({"messages": [ToolMessage(content="[]", tool_call_id="1", name="search_web")]}) == "reflection"
    assert route_after_auto_tools({"messages": [ToolMessage(content="Error: 503", tool_call_id="1", name="search_web")]}) == "reflection"
    assert route_after_auto_tools({"messages": [ToolMessage(content='[{"title": "OK"}]', tool_call_id="1", name="search_web")]}) == "executor"


async def test_restore_and_swap_tools_validate_and_update_draft_state(monkeypatch: pytest.MonkeyPatch):
    """Bug #11 Prove-It test: restore_day, restore_stop, and swap_days validate args and mutate draft."""
    # Invalid args to draft_swap_days must fail schema validation in validate_tool_call
    bad_swap = validate_tool_call({
        "itinerary_draft": _sample_draft(),
        "messages": [
            AIMessage(
                content="",
                tool_calls=[{"id": "c_swap", "name": "draft_swap_days", "args": {"day_a": "bad"}}],
            )
        ],
    })
    assert bad_swap["validation_error"] == "Partial tool failure."
    assert "Invalid JSON arguments" in bad_swap["messages"][0].content

    fake_llm = ScriptedToolChatModel(messages=iter([AIMessage(content="Swapped days and restored items.")]))
    patch_all_get_llm(monkeypatch, lambda **_kwargs: fake_llm)

    draft = _sample_draft()
    state = {
        "itinerary_draft": draft,
        "messages": [
            HumanMessage(content="Restore day 2 and closed cafe, and swap day 1 with day 2."),
            AIMessage(content="", tool_calls=[
                {"id": "c1", "name": "draft_restore_day", "args": {"day_number": 2}},
                {"id": "c2", "name": "draft_restore_stop", "args": {"google_place_id": "ChIJ-ghost", "day_number": 1}},
                {"id": "c3", "name": "draft_swap_days", "args": {"day_a": 1, "day_b": 2}},
            ]),
            ToolMessage(
                content=json.dumps({"action": "restore_day", "is_draft": True, "day_number": 2}),
                tool_call_id="c1",
                name="draft_restore_day",
            ),
            ToolMessage(
                content=json.dumps({
                    "action": "restore_stop",
                    "is_draft": True,
                    "google_place_id": "ChIJ-ghost",
                    "day_number": 1,
                }),
                tool_call_id="c2",
                name="draft_restore_stop",
            ),
            ToolMessage(
                content=json.dumps({"action": "swap_days", "is_draft": True, "day_a": 1, "day_b": 2}),
                tool_call_id="c3",
                name="draft_swap_days",
            ),
        ],
    }

    result = await call_executor(state, {"configurable": {"thread_id": "t1"}})
    days_by_num = {d["dayNumber"]: d for d in result["itinerary_draft"]["days"]}

    # Day 2 stops (ChIJ-C) should now live under dayNumber=1, and Day 1 should not be deleted
    assert days_by_num[1]["isDraftDeleted"] is False
    assert days_by_num[1]["stops"][0]["googlePlaceId"] == "ChIJ-C"
    # Previous Day 1 (with restored ChIJ-ghost) should now live under dayNumber=2
    ghost_stop = next(s for s in days_by_num[2]["stops"] if s["googlePlaceId"] == "ChIJ-ghost")
    assert ghost_stop["isDraftDeleted"] is False
