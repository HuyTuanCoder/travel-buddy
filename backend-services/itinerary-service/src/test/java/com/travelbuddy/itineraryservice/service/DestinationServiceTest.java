package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.CreateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.DestinationResponse;
import com.travelbuddy.itineraryservice.dto.UpdateItineraryRequest;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.location.grpc.PlaceInfo;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Trips grouped into the places they go to, against a real in-memory database. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, DestinationService.class, ItineraryMapper.class, AccessGuard.class})
class DestinationServiceTest {

  private static final String ME = "me";

  @Autowired private ItineraryService itineraryService;
  @Autowired private DestinationService destinationService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private UUID trip(String owner, String title, String placeId, String placeName, LocalDate start) {
    CreateItineraryRequest request = new CreateItineraryRequest(title, "UTC");
    if (placeId != null) {
      request.setDestinationName(placeName);
      request.setDestinationPlaceId(placeId);
    }
    if (start != null) {
      request.setStartDate(start);
      request.setEndDate(start.plusDays(2));
    }
    UUID id = itineraryService.createItinerary(request, owner).getId();
    entityManager.flush();
    entityManager.clear();
    return id;
  }

  private static PlaceInfo place(String id, String address, double lat, double lng) {
    return PlaceInfo.newBuilder().setGooglePlaceId(id).setName(id).setFormattedAddress(address)
        .setLatitude(lat).setLongitude(lng).build();
  }

  @Test
  void groupsTripsByPlaceNewestFirstWithCoordinatesAndCountry() {
    trip(ME, "Kyoto 2024", "p-kyoto", "Kyoto, Japan", LocalDate.of(2024, 4, 1));
    trip(ME, "Kyoto 2026", "p-kyoto", "Kyoto, Japan", LocalDate.of(2026, 4, 1));
    trip(ME, "Lisbon", "p-lisbon", "Lisbon, Portugal", LocalDate.of(2025, 6, 1));
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of(
        "p-kyoto", place("p-kyoto", "Kyoto, Japan", 35.01, 135.76),
        "p-lisbon", place("p-lisbon", "Lisbon, Portugal", 38.72, -9.14)));

    List<DestinationResponse> places = destinationService.listDestinations(ME);

    assertEquals(2, places.size());
    DestinationResponse kyoto = places.stream().filter(p -> p.placeId().equals("p-kyoto")).findFirst().orElseThrow();
    assertEquals("Kyoto, Japan", kyoto.name());
    assertEquals("Japan", kyoto.country());
    assertEquals(35.01, kyoto.latitude());
    assertEquals(135.76, kyoto.longitude());
    assertEquals(List.of("Kyoto 2026", "Kyoto 2024"), kyoto.trips().stream().map(DestinationResponse.Trip::title).toList());
  }

  @Test
  void asksForEachPlaceOnceInOneBatch() {
    trip(ME, "A", "p-1", "One", LocalDate.of(2026, 1, 1));
    trip(ME, "B", "p-1", "One", LocalDate.of(2026, 2, 1));
    trip(ME, "C", "p-2", "Two", LocalDate.of(2026, 3, 1));
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of());

    destinationService.listDestinations(ME);

    verify(locationGrpcClient).fetchPlaces(org.mockito.ArgumentMatchers.argThat(ids -> ids.size() == 2 && ids.containsAll(List.of("p-1", "p-2"))));
  }

  @Test
  void leavesOutTripsWithoutADestinationAndCancelledOnes() {
    trip(ME, "Nowhere", null, null, null);
    UUID cancelled = trip(ME, "Called off", "p-x", "Elsewhere", LocalDate.of(2026, 5, 1));
    UpdateItineraryRequest cancel = new UpdateItineraryRequest();
    cancel.setStatus(ItineraryStatus.CANCELLED);
    itineraryService.updateItinerary(cancelled, cancel, ME);
    entityManager.flush();
    entityManager.clear();

    assertTrue(destinationService.listDestinations(ME).isEmpty());
    verifyNoInteractions(locationGrpcClient);
  }

  @Test
  void onlyCountsTheCallersOwnTrips() {
    trip("someone-else", "Theirs", "p-secret", "Secret place", LocalDate.of(2026, 1, 1));
    trip(ME, "Mine", "p-mine", "My place", LocalDate.of(2026, 1, 1));
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of());

    List<DestinationResponse> places = destinationService.listDestinations(ME);

    assertEquals(List.of("p-mine"), places.stream().map(DestinationResponse::placeId).toList());
  }

  @Test
  void keepsAnArchivedTripAndStillListsAPlaceTheLocationServiceCannotFind() {
    UUID id = trip(ME, "Old", "p-old", "Old town, Italy", LocalDate.of(2020, 1, 1));
    itineraryService.setArchived(id, ME, true);
    entityManager.flush();
    entityManager.clear();
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of());

    List<DestinationResponse> places = destinationService.listDestinations(ME);

    assertEquals(1, places.size());
    assertEquals("Old town, Italy", places.get(0).name());
    assertNull(places.get(0).latitude());
    assertNull(places.get(0).country());
  }

  @Test
  void treatsAPlaceAtZeroZeroAsNotLocated() {
    trip(ME, "Lost", "p-zero", "Somewhere", LocalDate.of(2026, 1, 1));
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of("p-zero", place("p-zero", "Somewhere", 0, 0)));

    assertNull(destinationService.listDestinations(ME).get(0).longitude());
  }

  @Test
  void readsTheCountryFromTheLastPartOfTheAddress() {
    assertEquals("Japan", DestinationService.countryOf("Kyoto, Japan"));
    assertEquals("USA", DestinationService.countryOf("Austin, TX, USA"));
    assertEquals("Singapore", DestinationService.countryOf("Singapore"));
    assertNull(DestinationService.countryOf(""));
    assertNull(DestinationService.countryOf(null));
  }
}
