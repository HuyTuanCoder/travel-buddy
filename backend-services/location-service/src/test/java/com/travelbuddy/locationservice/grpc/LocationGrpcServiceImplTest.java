package com.travelbuddy.locationservice.grpc;

import com.travelbuddy.location.grpc.AddLocationRequest;
import com.travelbuddy.location.grpc.AddLocationResponse;
import com.travelbuddy.location.grpc.GetPlacesBatchRequest;
import com.travelbuddy.location.grpc.GetPlacesBatchResponse;
import com.travelbuddy.location.grpc.LocationGrpcServiceGrpc;
import com.travelbuddy.locationservice.model.Place;
import com.travelbuddy.locationservice.service.PlaceService;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * In-process gRPC endpoint tests for {@link LocationGrpcServiceImpl} using
 * {@link InProcessServerBuilder} without network sockets.
 */
@ExtendWith(MockitoExtension.class)
class LocationGrpcServiceImplTest {

  @Mock
  private PlaceService placeService;

  private Server server;
  private ManagedChannel channel;
  private LocationGrpcServiceGrpc.LocationGrpcServiceBlockingStub stub;

  @BeforeEach
  void setUp() throws Exception {
    String serverName = InProcessServerBuilder.generateName();
    server = InProcessServerBuilder.forName(serverName)
        .directExecutor()
        .addService(new LocationGrpcServiceImpl(placeService))
        .build()
        .start();
    channel = InProcessChannelBuilder.forName(serverName)
        .directExecutor()
        .build();
    stub = LocationGrpcServiceGrpc.newBlockingStub(channel);
  }

  @AfterEach
  void tearDown() throws Exception {
    channel.shutdownNow();
    server.shutdownNow();
    channel.awaitTermination(5, TimeUnit.SECONDS);
    server.awaitTermination(5, TimeUnit.SECONDS);
  }

  @Test
  void getPlacesBatch_mapsPlacesAndNullOptionalFieldsCleanly() {
    Place place = new Place();
    place.setGooglePlaceId("ChIJ-1");
    place.setName("Senso-ji");
    place.setFormattedAddress(null);
    place.setLatitude(35.7148);
    place.setLongitude(139.7967);
    place.setPhotoReference(null);
    place.setPlaceTypes(null);
    when(placeService.getPlacesBatch(List.of("ChIJ-1", "ChIJ-missing"))).thenReturn(List.of(place));

    GetPlacesBatchResponse response = stub.getPlacesBatch(
        GetPlacesBatchRequest.newBuilder()
            .addGooglePlaceIds("ChIJ-1")
            .addGooglePlaceIds("ChIJ-missing")
            .build()
    );

    assertEquals(1, response.getPlacesCount());
    assertEquals("Senso-ji", response.getPlacesMap().get("ChIJ-1").getName());
    assertEquals("", response.getPlacesMap().get("ChIJ-1").getFormattedAddress());
  }

  @Test
  void addLocation_returnsHydratedPlaceOnSuccess() {
    Place place = new Place();
    place.setGooglePlaceId("ChIJ-2");
    place.setName("Ueno Park");
    place.setFormattedAddress("Tokyo");
    place.setLatitude(35.7156);
    place.setLongitude(139.7745);
    place.setPhotoReference("photo-2");
    place.setPlaceTypes("park");
    when(placeService.addPlace("ChIJ-2")).thenReturn(place);

    AddLocationResponse response = stub.addLocation(
        AddLocationRequest.newBuilder().setGooglePlaceId("ChIJ-2").build()
    );

    assertEquals("Ueno Park", response.getPlace().getName());
    assertEquals("photo-2", response.getPlace().getPhotoReference());
  }

  @Test
  void addLocation_returnsInvalidArgumentWhenPlaceIdIsBlank() {
    StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
        stub.addLocation(AddLocationRequest.newBuilder().setGooglePlaceId("   ").build())
    );

    assertEquals(Status.Code.INVALID_ARGUMENT, ex.getStatus().getCode());
    verifyNoInteractions(placeService);
  }

  @Test
  void getPlacesBatch_mapsInternalStatusWhenServiceThrowsUnexpectedly() {
    when(placeService.getPlacesBatch(List.of("ChIJ-boom")))
        .thenThrow(new RuntimeException("DB unavailable"));

    StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
        stub.getPlacesBatch(GetPlacesBatchRequest.newBuilder().addGooglePlaceIds("ChIJ-boom").build())
    );

    assertEquals(Status.Code.INTERNAL, ex.getStatus().getCode());
  }

  @Test
  void addLocation_mapsInternalStatusWhenServiceFails() {
    when(placeService.addPlace("ChIJ-err")).thenThrow(new RuntimeException("Google timeout"));

    StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
        stub.addLocation(AddLocationRequest.newBuilder().setGooglePlaceId("ChIJ-err").build())
    );

    assertEquals(Status.Code.INTERNAL, ex.getStatus().getCode());
  }
}
