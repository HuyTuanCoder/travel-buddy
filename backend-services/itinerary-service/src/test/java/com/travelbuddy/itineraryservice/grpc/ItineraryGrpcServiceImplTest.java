package com.travelbuddy.itineraryservice.grpc;

import com.travelbuddy.itinerary.grpc.AddStopGrpcRequest;
import com.travelbuddy.itinerary.grpc.EmptyGrpcResponse;
import com.travelbuddy.itinerary.grpc.ItineraryGrpcServiceGrpc;
import com.travelbuddy.itinerary.grpc.MoveStopGrpcRequest;
import com.travelbuddy.itinerary.grpc.RemoveStopGrpcRequest;
import com.travelbuddy.itinerary.grpc.StopTypeGrpc;
import com.travelbuddy.itinerary.grpc.TripStopGrpcResponse;
import com.travelbuddy.itinerary.grpc.UpdateStopGrpcRequest;
import com.travelbuddy.itinerary.grpc.VerifyTripMembershipGrpcRequest;
import com.travelbuddy.itineraryservice.dto.TripStopResponse;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.service.AccessGuard;
import com.travelbuddy.itineraryservice.service.TimelineService;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * In-process gRPC endpoint tests for {@link ItineraryGrpcServiceImpl} verifying
 * StopType enum mapping (including HOTEL <-> LODGING) and gRPC status code translation.
 */
@ExtendWith(MockitoExtension.class)
class ItineraryGrpcServiceImplTest {

  @Mock
  private TimelineService timelineService;

  @Mock
  private ItineraryDayRepository dayRepository;

  @Mock
  private AccessGuard accessGuard;

  private Server server;
  private ManagedChannel channel;
  private ItineraryGrpcServiceGrpc.ItineraryGrpcServiceBlockingStub stub;

  @BeforeEach
  void setUp() throws Exception {
    String serverName = InProcessServerBuilder.generateName();
    server = InProcessServerBuilder.forName(serverName)
        .directExecutor()
        .addService(new ItineraryGrpcServiceImpl(timelineService, dayRepository, accessGuard))
        .build()
        .start();
    channel = InProcessChannelBuilder.forName(serverName)
        .directExecutor()
        .build();
    stub = ItineraryGrpcServiceGrpc.newBlockingStub(channel);
  }

  @AfterEach
  void tearDown() throws Exception {
    channel.shutdownNow();
    server.shutdownNow();
    channel.awaitTermination(5, TimeUnit.SECONDS);
    server.awaitTermination(5, TimeUnit.SECONDS);
  }

  @ParameterizedTest
  @CsvSource({
      "ATTRACTION, ATTRACTION",
      "RESTAURANT, RESTAURANT",
      "HOTEL, LODGING",
      "TRANSIT, TRANSIT"
  })
  void addStop_mapsEveryStopTypeIncludingHotelToLodging(
      StopTypeGrpc grpcType, StopType domainType) {
    UUID tripId = UUID.randomUUID();
    UUID dayId = UUID.randomUUID();
    ItineraryDay day = new ItineraryDay();
    day.setId(dayId);
    day.setDayNumber(1);

    TripStopResponse dto = new TripStopResponse();
    dto.setId(UUID.randomUUID());
    dto.setGooglePlaceId("ChIJ-1");
    dto.setVisitOrder(1);
    dto.setStopType(domainType);
    dto.setArrivalTime(LocalTime.of(9, 0));
    dto.setDepartureTime(LocalTime.of(11, 0));
    dto.setEstimatedCost(new BigDecimal("40.00"));
    dto.setUserNotes("Check-in");
    dto.setLocationName("Grand Hotel");
    dto.setAddress("100 Main St");
    dto.setLatitude(35.0);
    dto.setLongitude(135.0);
    dto.setImageUrl("https://img.test/1");

    when(dayRepository.findByItineraryIdAndDayNumber(tripId, 1)).thenReturn(Optional.of(day));
    when(timelineService.addStop(eq(dayId), any(), eq("user-1"))).thenReturn(dto);

    TripStopGrpcResponse reply = stub.addStop(
        AddStopGrpcRequest.newBuilder()
            .setTripId(tripId.toString())
            .setDayNumber(1)
            .setUserId("user-1")
            .setGooglePlaceId("ChIJ-1")
            .setStopType(grpcType)
            .setArrivalTime("09:00")
            .setDepartureTime("11:00")
            .setEstimatedCost("40.00")
            .setUserNotes("Check-in")
            .build()
    );

    assertEquals(grpcType, reply.getStopType());
    assertEquals("Grand Hotel", reply.getLocationName());

    ArgumentCaptor<com.travelbuddy.itineraryservice.dto.AddStopRequest> dtoCaptor =
        ArgumentCaptor.forClass(com.travelbuddy.itineraryservice.dto.AddStopRequest.class);
    verify(timelineService).addStop(eq(dayId), dtoCaptor.capture(), eq("user-1"));
    com.travelbuddy.itineraryservice.dto.AddStopRequest captured = dtoCaptor.getValue();
    assertEquals("ChIJ-1", captured.getGooglePlaceId());
    assertEquals(domainType, captured.getStopType());
    assertEquals(LocalTime.of(9, 0), captured.getArrivalTime());
    assertEquals(LocalTime.of(11, 0), captured.getDepartureTime());
    assertEquals(new BigDecimal("40.00"), captured.getEstimatedCost());
    assertEquals("Check-in", captured.getUserNotes());
  }

  @Test
  void updateMoveAndRemoveStop_succeedAndMapDomainErrorsToGrpcStatuses() {
    UUID stopId = UUID.randomUUID();
    UUID tripId = UUID.randomUUID();
    UUID dayId = UUID.randomUUID();
    ItineraryDay day = new ItineraryDay();
    day.setId(dayId);

    TripStopResponse updated = new TripStopResponse();
    updated.setId(stopId);
    updated.setGooglePlaceId("ChIJ-2");
    updated.setVisitOrder(2);
    updated.setStopType(StopType.LODGING);

    when(timelineService.updateStop(eq(stopId), any(), eq("user-1"))).thenReturn(updated);
    TripStopGrpcResponse updateReply = stub.updateStop(
        UpdateStopGrpcRequest.newBuilder()
            .setStopId(stopId.toString())
            .setUserId("user-1")
            .setStopType(StopTypeGrpc.HOTEL)
            .setArrivalTime("15:00")
            .build()
    );
    assertEquals(StopTypeGrpc.HOTEL, updateReply.getStopType());
    ArgumentCaptor<com.travelbuddy.itineraryservice.dto.UpdateStopRequest> updateCaptor =
        ArgumentCaptor.forClass(com.travelbuddy.itineraryservice.dto.UpdateStopRequest.class);
    verify(timelineService).updateStop(eq(stopId), updateCaptor.capture(), eq("user-1"));
    assertEquals(StopType.LODGING, updateCaptor.getValue().getStopType());
    assertEquals(LocalTime.of(15, 0), updateCaptor.getValue().getArrivalTime());

    when(dayRepository.findByItineraryIdAndDayNumber(tripId, 2)).thenReturn(Optional.of(day));
    when(timelineService.moveStop(eq(stopId), any(), eq("user-1"))).thenReturn(updated);
    TripStopGrpcResponse moveReply = stub.moveStop(
        MoveStopGrpcRequest.newBuilder()
            .setStopId(stopId.toString())
            .setTripId(tripId.toString())
            .setTargetDayNumber(2)
            .setUserId("user-1")
            .build()
    );
    assertEquals(stopId.toString(), moveReply.getId());
    ArgumentCaptor<com.travelbuddy.itineraryservice.dto.MoveStopRequest> moveCaptor =
        ArgumentCaptor.forClass(com.travelbuddy.itineraryservice.dto.MoveStopRequest.class);
    verify(timelineService).moveStop(eq(stopId), moveCaptor.capture(), eq("user-1"));
    assertEquals(dayId, moveCaptor.getValue().getTargetDayId());
    assertNull(moveCaptor.getValue().getTargetVisitOrder());

    EmptyGrpcResponse removeReply = stub.removeStop(
        RemoveStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setUserId("user-1").build()
    );
    assertTrue(removeReply.getSuccess());

    doThrow(new AccessDeniedException("Forbidden"))
        .when(timelineService).removeStop(stopId, "viewer");
    StatusRuntimeException denied = assertThrows(StatusRuntimeException.class, () ->
        stub.removeStop(RemoveStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setUserId("viewer").build())
    );
    assertEquals(Status.Code.PERMISSION_DENIED, denied.getStatus().getCode());

    doThrow(new com.travelbuddy.itineraryservice.exception.InvalidRequestException("Invalid order"))
        .when(timelineService).removeStop(stopId, "bad-req");
    StatusRuntimeException invalidReq = assertThrows(StatusRuntimeException.class, () ->
        stub.removeStop(RemoveStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setUserId("bad-req").build())
    );
    assertEquals(Status.Code.INVALID_ARGUMENT, invalidReq.getStatus().getCode());

    doThrow(new RuntimeException("DB crashed"))
        .when(timelineService).removeStop(stopId, "boom");
    StatusRuntimeException internal = assertThrows(StatusRuntimeException.class, () ->
        stub.removeStop(RemoveStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setUserId("boom").build())
    );
    assertEquals(Status.Code.INTERNAL, internal.getStatus().getCode());

    when(dayRepository.findByItineraryIdAndDayNumber(tripId, 99)).thenReturn(Optional.empty());
    StatusRuntimeException notFound = assertThrows(StatusRuntimeException.class, () ->
        stub.addStop(AddStopGrpcRequest.newBuilder().setTripId(tripId.toString()).setDayNumber(99).setUserId("u1").build())
    );
    assertEquals(Status.Code.NOT_FOUND, notFound.getStatus().getCode());

    // Add stop with minimal empty optional fields and null response optionals
    TripStopResponse minimal = new TripStopResponse();
    minimal.setId(stopId);
    when(dayRepository.findByItineraryIdAndDayNumber(tripId, 1)).thenReturn(Optional.of(day));
    when(timelineService.addStop(eq(dayId), any(), eq("user-1"))).thenReturn(minimal);
    TripStopGrpcResponse minimalReply = stub.addStop(
        AddStopGrpcRequest.newBuilder().setTripId(tripId.toString()).setDayNumber(1).setUserId("user-1").build()
    );
    assertEquals("", minimalReply.getGooglePlaceId());

    // Update stop with all fields populated + empty-fields variant + INVALID_ARGUMENT error
    when(timelineService.updateStop(eq(stopId), any(), eq("user-2"))).thenReturn(minimal);
    stub.updateStop(
        UpdateStopGrpcRequest.newBuilder()
            .setStopId(stopId.toString())
            .setUserId("user-2")
            .setStopType(StopTypeGrpc.ATTRACTION)
            .setArrivalTime("10:00")
            .setDepartureTime("11:00")
            .setEstimatedCost("15.00")
            .setUserNotes("Note")
            .build()
    );
    ArgumentCaptor<com.travelbuddy.itineraryservice.dto.UpdateStopRequest> fullUpdateCaptor =
        ArgumentCaptor.forClass(com.travelbuddy.itineraryservice.dto.UpdateStopRequest.class);
    verify(timelineService).updateStop(eq(stopId), fullUpdateCaptor.capture(), eq("user-2"));
    assertEquals(StopType.ATTRACTION, fullUpdateCaptor.getValue().getStopType());
    assertEquals(LocalTime.of(10, 0), fullUpdateCaptor.getValue().getArrivalTime());
    assertEquals(LocalTime.of(11, 0), fullUpdateCaptor.getValue().getDepartureTime());
    assertEquals(new BigDecimal("15.00"), fullUpdateCaptor.getValue().getEstimatedCost());
    assertEquals("Note", fullUpdateCaptor.getValue().getUserNotes());

    when(timelineService.updateStop(eq(stopId), any(), eq("user-empty"))).thenReturn(minimal);
    stub.updateStop(
        UpdateStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setUserId("user-empty").build()
    );
    ArgumentCaptor<com.travelbuddy.itineraryservice.dto.UpdateStopRequest> emptyUpdateCaptor =
        ArgumentCaptor.forClass(com.travelbuddy.itineraryservice.dto.UpdateStopRequest.class);
    verify(timelineService).updateStop(eq(stopId), emptyUpdateCaptor.capture(), eq("user-empty"));
    assertNull(emptyUpdateCaptor.getValue().getStopType());
    assertNull(emptyUpdateCaptor.getValue().getArrivalTime());
    assertNull(emptyUpdateCaptor.getValue().getDepartureTime());
    assertNull(emptyUpdateCaptor.getValue().getEstimatedCost());
    assertNull(emptyUpdateCaptor.getValue().getUserNotes());

    StatusRuntimeException badUuid = assertThrows(StatusRuntimeException.class, () ->
        stub.updateStop(UpdateStopGrpcRequest.newBuilder().setStopId("not-a-uuid").setUserId("u1").build())
    );
    assertEquals(Status.Code.INVALID_ARGUMENT, badUuid.getStatus().getCode());

    StatusRuntimeException moveNotFound = assertThrows(StatusRuntimeException.class, () ->
        stub.moveStop(MoveStopGrpcRequest.newBuilder().setStopId(stopId.toString()).setTripId(tripId.toString()).setTargetDayNumber(99).setUserId("u1").build())
    );
    assertEquals(Status.Code.NOT_FOUND, moveNotFound.getStatus().getCode());
  }

  @Test
  void verifyTripMembership_succeedsForMember() {
    UUID tripId = UUID.randomUUID();
    when(accessGuard.verifyMembership(tripId, "user-1")).thenReturn(new ItineraryMember());

    EmptyGrpcResponse reply = stub.verifyTripMembership(
        VerifyTripMembershipGrpcRequest.newBuilder()
            .setTripId(tripId.toString())
            .setUserId("user-1")
            .build());

    assertTrue(reply.getSuccess());
  }

  @Test
  void verifyAiAccess_succeedsWhenAllowedAndMapsRefusalAndBadIdsToGrpcCodes() {
    UUID tripId = UUID.randomUUID();
    // lenient: the strict stubbing check would flag the editor call below as a mismatch with this viewer stub
    org.mockito.Mockito.lenient().doThrow(new AccessDeniedException("viewers cannot use the AI"))
        .when(accessGuard).verifyAiAccess(tripId, "viewer");

    assertTrue(stub.verifyAiAccess(VerifyTripMembershipGrpcRequest.newBuilder()
        .setTripId(tripId.toString()).setUserId("editor").build()).getSuccess());

    StatusRuntimeException denied = assertThrows(StatusRuntimeException.class, () ->
        stub.verifyAiAccess(VerifyTripMembershipGrpcRequest.newBuilder()
            .setTripId(tripId.toString()).setUserId("viewer").build()));
    assertEquals(Status.Code.PERMISSION_DENIED, denied.getStatus().getCode());

    StatusRuntimeException invalid = assertThrows(StatusRuntimeException.class, () ->
        stub.verifyAiAccess(VerifyTripMembershipGrpcRequest.newBuilder()
            .setTripId("not-a-uuid").setUserId("editor").build()));
    assertEquals(Status.Code.INVALID_ARGUMENT, invalid.getStatus().getCode());
  }

  @Test
  void verifyTripMembership_mapsNonMemberToPermissionDeniedAndBadTripIdToInvalidArgument() {
    UUID tripId = UUID.randomUUID();
    when(accessGuard.verifyMembership(tripId, "intruder"))
        .thenThrow(new AccessDeniedException("not a member"));

    StatusRuntimeException denied = assertThrows(StatusRuntimeException.class, () ->
        stub.verifyTripMembership(VerifyTripMembershipGrpcRequest.newBuilder()
            .setTripId(tripId.toString()).setUserId("intruder").build()));
    assertEquals(Status.Code.PERMISSION_DENIED, denied.getStatus().getCode());

    StatusRuntimeException invalid = assertThrows(StatusRuntimeException.class, () ->
        stub.verifyTripMembership(VerifyTripMembershipGrpcRequest.newBuilder()
            .setTripId("not-a-uuid").setUserId("user-1").build()));
    assertEquals(Status.Code.INVALID_ARGUMENT, invalid.getStatus().getCode());
  }
}
