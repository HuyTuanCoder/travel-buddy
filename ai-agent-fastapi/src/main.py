from contextlib import asynccontextmanager

import redis.asyncio as redis
import structlog
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver

from src.api.chat_routes import router as chat_router
from src.core.config import settings
from src.core.database import DATABASE_URL
from src.core.telemetry import setup_telemetry

setup_telemetry()
logger = structlog.get_logger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    psycopg_url = DATABASE_URL.replace("postgresql+asyncpg://", "postgresql://")
    async with AsyncPostgresSaver.from_conn_string(psycopg_url) as checkpointer:
        await checkpointer.setup()
        logger.info("LangGraph checkpointer tables verified in Postgres")

    import src.schemas.database  # noqa: F401 — ensure ORM models are registered on Base.metadata
    from src.core.database import Base, engine

    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
        logger.info("Custom database tables verified in Postgres")

    # Shared async Redis pool reused across SSE streams; closed cleanly on shutdown.
    app.state.redis = redis.from_url(settings.REDIS_URL)
    try:
        yield
    finally:
        await app.state.redis.aclose()
        logger.info("Server shutting down")

app = FastAPI(
    title="Travel Buddy AI",
    description="LangGraph Agent orchestration layer",
    version="1.0.0",
    lifespan=lifespan
)

app.include_router(chat_router, prefix="/ai")

@app.get("/")
def health_check():
    return {"status": "AI is alive and breathing."}

@app.exception_handler(Exception)
async def global_exception_handler(request: Request, exc: Exception):
    """
    Catch-all exception handler to ensure all unhandled errors are logged via structlog
    and returned as a strict HTTP 500 JSON response, enforcing API discipline.
    """
    logger.error("Unhandled REST API Error", path=request.url.path, error=str(exc), exc_info=True)
    return JSONResponse(
        status_code=500,
        content={"detail": "An internal system error occurred. It has been logged for investigation."}
    )

@app.post("/ai/test-echo")
async def test_echo(request: Request):
    body = await request.body()
    headers = dict(request.headers)
    return {"headers": headers, "body_length": len(body), "body": body.decode('utf-8', errors='replace')}
