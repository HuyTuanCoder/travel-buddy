"""
Worker hygiene: the limits that keep one bad job, a hung Gemini call or a deploy from taking the
AI worker down with it. The time limits must nest, each shorter than the one outside it:
one Gemini call < the task's soft limit < its hard limit < Docker's shutdown grace period.
"""

from pathlib import Path

import pytest
import yaml

import src.core.config as core_config
from src.workers.setup import celery_app

COMPOSE_FILE = Path(__file__).resolve().parents[3] / "docker-compose.yml"


def _worker_service() -> dict:
    return yaml.safe_load(COMPOSE_FILE.read_text())["services"]["ai-agent-celery"]


def test_each_gemini_call_has_a_timeout_and_a_small_retry_budget(monkeypatch: pytest.MonkeyPatch):
    created: list[dict] = []
    monkeypatch.setattr(core_config, "ChatVertexAI", lambda **kwargs: created.append(kwargs))

    core_config.get_llm()

    assert created[0]["timeout"] == core_config.LLM_CALL_TIMEOUT_SECONDS
    assert created[0]["max_retries"] == core_config.LLM_MAX_RETRIES


def test_time_limits_nest_from_one_call_up_to_a_deploy():
    grace_seconds = int(_worker_service()["stop_grace_period"].removesuffix("s"))

    assert (
        core_config.LLM_CALL_TIMEOUT_SECONDS
        < celery_app.conf.task_soft_time_limit
        < celery_app.conf.task_time_limit
        < grace_seconds
    )


def test_the_worker_runs_a_fixed_number_of_jobs_and_recycles_its_processes():
    conf = celery_app.conf
    assert conf.worker_concurrency == 8
    assert conf.worker_prefetch_multiplier == 1  # a child holds only the job it is running
    assert conf.task_acks_late is True  # a job leaves the queue only after it finished
    assert conf.worker_max_tasks_per_child == 100
    assert conf.worker_max_memory_per_child == 1_000_000


def test_the_worker_container_restarts_and_is_health_checked_through_the_worker_itself():
    service = _worker_service()

    assert service["restart"] == "unless-stopped"
    check = " ".join(service["healthcheck"]["test"])
    assert "inspect ping" in check and "celery@$$HOSTNAME" in check
