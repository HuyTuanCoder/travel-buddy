"""
Shared pytest configuration, import-time environment bootstrap, and deterministic test doubles
for ``ai-agent-fastapi`` Layer 1 offline tests.
"""

import os
import sys
from pathlib import Path
from typing import Any, Iterator, Optional

# Ensure tests resolve ``src.*`` from this repository worktree rather than any stale editable install.
SERVICE_ROOT = Path(__file__).resolve().parents[1]
for _path_entry in (str(SERVICE_ROOT), str(SERVICE_ROOT / "src" / "generated")):
    if _path_entry not in sys.path:
        sys.path.insert(0, _path_entry)

# Populate required Settings() variables BEFORE any ``src.*`` module imports ``src.core.config.settings``.
_TEST_ENV_DEFAULTS = {
    "ENV": "test",
    "AI_AGENT_PORT": "8007",
    "DATABASE_URL": "postgresql+asyncpg://test:test@localhost:5432/test_db",
    "REDIS_URL": "redis://localhost:6379/0",
    "RABBITMQ_URL": "amqp://guest:guest@localhost:5672//",
    "QDRANT_URL": "http://localhost:6333",
    "GOOGLE_MAPS_API_KEY": "test-google-maps-key",
    "TAVILY_API_KEY": "test-tavily-key",
    "ITINERARY_GRPC_URL": "localhost:9091",
    "LOCATION_GRPC_URL": "localhost:9090",
    "GCP_PROJECT_ID": "test-gcp-project",
    "GCP_LOCATION": "us-central1",
    "LANGFUSE_PUBLIC_KEY": "",
    "LANGFUSE_SECRET_KEY": "",
    "LANGFUSE_HOST": "",
}
for _key, _value in _TEST_ENV_DEFAULTS.items():
    os.environ.setdefault(_key, _value)

import pytest  # noqa: E402
from langchain_core.language_models.fake_chat_models import GenericFakeChatModel  # noqa: E402
from langchain_core.messages import AIMessage  # noqa: E402
from qdrant_client import QdrantClient  # noqa: E402
from qdrant_client.http.models import Distance, VectorParams  # noqa: E402


class RecordingTask:
    """
    Stands in for a Celery task at the point where code publishes a job: records the job's keyword arguments
    in ``queued`` instead of sending it to RabbitMQ, or raises ``error`` the way a failed publish would.
    """

    def __init__(self, queued: Optional[list] = None, name: str = "fake_task", error: Optional[Exception] = None):
        self.queued = queued if queued is not None else []
        self.name = name
        self.error = error
        self.publish_options: list[dict] = []

    def apply_async(self, args: Any = None, kwargs: Optional[dict] = None, **options: Any) -> Any:
        if self.error is not None:
            raise self.error
        self.queued.append(kwargs or {})
        self.publish_options.append(options)
        from types import SimpleNamespace

        return SimpleNamespace(id=f"job-{len(self.queued)}")


class _StructuredStubRunnable:
    """Minimal sync/async runnable stub returning pre-scripted structured outputs."""

    def __init__(self, iterator: Iterator[Any]):
        self._iterator = iterator

    def invoke(self, *_args: Any, **_kwargs: Any) -> Any:
        return next(self._iterator)

    async def ainvoke(self, *_args: Any, **_kwargs: Any) -> Any:
        return next(self._iterator)


class ScriptedToolChatModel(GenericFakeChatModel):
    """
    Deterministic LangChain chat model test double accepting ``bind_tools()``,
    ``with_config()``, and ``with_structured_output()`` without network calls.
    """

    structured_outputs: Optional[Iterator[Any]] = None

    def bind_tools(self, tools: Any, **kwargs: Any) -> "ScriptedToolChatModel":
        return self

    def with_config(self, config: Any = None, **kwargs: Any) -> "ScriptedToolChatModel":
        return self

    def with_structured_output(self, schema: Any, **kwargs: Any) -> _StructuredStubRunnable:
        if self.structured_outputs is None:
            raise AssertionError(
                f"with_structured_output({schema}) called, but no structured_outputs iterator was scripted."
            )
        return _StructuredStubRunnable(self.structured_outputs)


_GET_LLM_MODULES = (
    "src.core.config",
    "src.agent.nodes.router",
    "src.agent.nodes.planner",
    "src.agent.nodes.llm_node",
    "src.agent.nodes.critic",
    "src.agent.nodes.speaker",
    "src.agent.nodes.early_exit",
    "src.agent.nodes.reflection",
    "src.memory.extractor",
)


def patch_all_get_llm(monkeypatch: pytest.MonkeyPatch, llm_factory: Any) -> None:
    """Patch every module-level and config-level ``get_llm`` reference to return scripted fake models."""
    for module_path in _GET_LLM_MODULES:
        try:
            module = __import__(module_path, fromlist=["get_llm"])
        except ImportError:
            continue
        if hasattr(module, "get_llm"):
            monkeypatch.setattr(module, "get_llm", llm_factory)


@pytest.fixture
def noop_telemetry(monkeypatch: pytest.MonkeyPatch) -> list[tuple[str, str]]:
    """Capture node thought broadcasts in memory instead of opening Redis connections."""
    events: list[tuple[str, str]] = []

    async def _fake_publish_thought(channel: str, message: str) -> None:
        events.append((channel, message))

    for module_path in (
        "src.core.telemetry",
        "src.agent.graph",
        "src.agent.nodes.router",
        "src.agent.nodes.rag_injector",
        "src.agent.nodes.planner",
        "src.agent.nodes.critic",
        "src.agent.nodes.early_exit",
        "src.agent.nodes.reflection",
    ):
        try:
            module = __import__(module_path, fromlist=["publish_thought"])
        except ImportError:
            continue
        if hasattr(module, "publish_thought"):
            monkeypatch.setattr(module, "publish_thought", _fake_publish_thought)

    return events


@pytest.fixture
def memory_qdrant_client(monkeypatch: pytest.MonkeyPatch) -> QdrantClient:
    """
    Provide a clean in-memory Qdrant instance pre-configured with ``travel_buddy_memory``
    so vector DB tests exercise real Qdrant filtering and payloads without Docker.
    """
    import src.memory.vector_db as vector_db

    client = QdrantClient(":memory:")
    client.create_collection(
        collection_name=vector_db.COLLECTION_NAME,
        vectors_config=VectorParams(size=384, distance=Distance.COSINE),
    )
    monkeypatch.setattr(vector_db, "_client", client)
    monkeypatch.setattr(vector_db, "get_qdrant_client", lambda: client)
    return client
