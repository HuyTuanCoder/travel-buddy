"""
Trip-level authorization for the AI plane.

The gateway only proves WHO the caller is (JWT -> X-User-Id). Whether that user may touch a given
trip is owned by itinerary-service, so every trip-scoped AI endpoint asks it via gRPC
``VerifyTripMembership`` before reading or writing anything for ``trip_id``.
"""
import grpc
import structlog
from fastapi import HTTPException

from src.core.config import settings
from src.generated import itinerary_pb2, itinerary_pb2_grpc

logger = structlog.get_logger(__name__)

# Per-hop deadline in seconds: a hung itinerary-service must not hang the AI API.
VERIFY_TIMEOUT_SECONDS = 3


async def verify_trip_membership(trip_id: str, user_id: str) -> None:
    """
    Raises HTTPException unless ``user_id`` is a member (any role) of ``trip_id``.

    * 403 - not a member (itinerary-service also answers this for unknown trips, so ids cannot be enumerated)
    * 400 - ``trip_id`` is not a valid UUID
    * 503 - itinerary-service unreachable or timed out. Fails CLOSED: no verdict means no access.
    """
    await _ask_itinerary_service("VerifyTripMembership", trip_id, user_id,
                                 denied_detail="You are not a member of this trip.")


async def verify_ai_access(trip_id: str, user_id: str) -> None:
    """
    Raises HTTPException unless ``user_id`` may USE the AI chat on ``trip_id``: owners and editors only.
    Viewers can read the trip but get 403 here, so nothing is queued for the agent on their behalf.
    Same 400 and 503 behavior as :func:`verify_trip_membership`.
    """
    await _ask_itinerary_service("VerifyAiAccess", trip_id, user_id,
                                 denied_detail="Only owners and editors can use the AI assistant on this trip.")


async def _ask_itinerary_service(rpc_name: str, trip_id: str, user_id: str, denied_detail: str) -> None:
    request = itinerary_pb2.VerifyTripMembershipGrpcRequest(trip_id=trip_id, user_id=user_id)
    try:
        # Async boundary: grpc.aio awaits the RPC without blocking the FastAPI event loop.
        async with grpc.aio.insecure_channel(settings.ITINERARY_GRPC_URL) as channel:
            stub = itinerary_pb2_grpc.ItineraryGrpcServiceStub(channel)
            await getattr(stub, rpc_name)(request, timeout=VERIFY_TIMEOUT_SECONDS)
    except grpc.aio.AioRpcError as e:
        code = e.code()
        if code == grpc.StatusCode.PERMISSION_DENIED:
            raise HTTPException(status_code=403, detail=denied_detail) from e
        if code == grpc.StatusCode.INVALID_ARGUMENT:
            raise HTTPException(status_code=400, detail="Invalid trip_id format. Must be a valid UUID.") from e
        logger.error("Trip authorization check failed", rpc=rpc_name, trip_id=trip_id, grpc_code=str(code), exc_info=True)
        raise HTTPException(status_code=503, detail="Trip authorization service unavailable.") from e
