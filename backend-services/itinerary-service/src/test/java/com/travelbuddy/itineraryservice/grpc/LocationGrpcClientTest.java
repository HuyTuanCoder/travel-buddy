package com.travelbuddy.itineraryservice.grpc;

import com.travelbuddy.location.grpc.GetPlacesBatchRequest;
import com.travelbuddy.location.grpc.GetPlacesBatchResponse;
import com.travelbuddy.location.grpc.LocationGrpcServiceGrpc;
import com.travelbuddy.location.grpc.PlaceInfo;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * In-process gRPC client tests for {@link LocationGrpcClient} verifying batch hydration,
 * empty-input short-circuit (cost guard), and graceful degradation on UNAVAILABLE.
 */
class LocationGrpcClientTest {

  private Server server;
  private ManagedChannel channel;

  @AfterEach
  void tearDown() throws Exception {
    if (channel != null) {
      channel.shutdownNow();
      channel.awaitTermination(5, TimeUnit.SECONDS);
    }
    if (server != null) {
      server.shutdownNow();
      server.awaitTermination(5, TimeUnit.SECONDS);
    }
  }

  private LocationGrpcClient wireClient(LocationGrpcServiceGrpc.LocationGrpcServiceImplBase impl)
      throws Exception {
    String name = InProcessServerBuilder.generateName();
    server = InProcessServerBuilder.forName(name).directExecutor().addService(impl).build().start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    return new LocationGrpcClient(LocationGrpcServiceGrpc.newBlockingStub(channel));
  }

  @Test
  void fetchPlaces_returnsHydratedMapAndSkipsRpcWhenEmpty() throws Exception {
    AtomicInteger rpcCalls = new AtomicInteger(0);
    LocationGrpcClient client = wireClient(new LocationGrpcServiceGrpc.LocationGrpcServiceImplBase() {
      @Override
      public void getPlacesBatch(GetPlacesBatchRequest request,
                                 StreamObserver<GetPlacesBatchResponse> responseObserver) {
        rpcCalls.incrementAndGet();
        responseObserver.onNext(GetPlacesBatchResponse.newBuilder()
            .putPlaces("ChIJ-1", PlaceInfo.newBuilder()
                .setGooglePlaceId("ChIJ-1")
                .setName("Kiyomizu-dera")
                .build())
            .build());
        responseObserver.onCompleted();
      }
    });

    assertTrue(client.fetchPlaces(Collections.emptyList()).isEmpty());
    assertTrue(client.fetchPlaces(null).isEmpty());
    assertEquals(0, rpcCalls.get());

    Map<String, PlaceInfo> places = client.fetchPlaces(List.of("ChIJ-1"));
    assertEquals(1, rpcCalls.get());
    assertEquals("Kiyomizu-dera", places.get("ChIJ-1").getName());
  }

  @Test
  void fetchPlaces_returnsEmptyMapGracefullyWhenLocationServiceUnavailable() throws Exception {
    LocationGrpcClient client = wireClient(new LocationGrpcServiceGrpc.LocationGrpcServiceImplBase() {
      @Override
      public void getPlacesBatch(GetPlacesBatchRequest request,
                                 StreamObserver<GetPlacesBatchResponse> responseObserver) {
        responseObserver.onError(Status.UNAVAILABLE.withDescription("down").asRuntimeException());
      }
    });

    Map<String, PlaceInfo> result = client.fetchPlaces(List.of("ChIJ-1"));
    assertTrue(result.isEmpty());
  }
}
