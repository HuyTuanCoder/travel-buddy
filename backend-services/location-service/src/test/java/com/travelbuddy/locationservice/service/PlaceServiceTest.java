package com.travelbuddy.locationservice.service;

import com.travelbuddy.locationservice.client.GooglePlacesClient;
import com.travelbuddy.locationservice.exception.GooglePlacesApiException;
import com.travelbuddy.locationservice.model.Place;
import com.travelbuddy.locationservice.repository.PlaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PlaceService} verifying cache-hit shortcuts, single-query batch
 * lookups (N+1 guard), and graceful degradation on partial Google API failures.
 */
@ExtendWith(MockitoExtension.class)
class PlaceServiceTest {

  @Mock
  private PlaceRepository placeRepository;

  @Mock
  private GooglePlacesClient googlePlacesClient;

  private PlaceService placeService;

  @BeforeEach
  void setUp() {
    placeService = new PlaceService(placeRepository, googlePlacesClient);
  }

  private Place makePlace(String placeId, String name) {
    Place place = new Place();
    place.setGooglePlaceId(placeId);
    place.setName(name);
    place.setFormattedAddress("Address " + name);
    place.setLatitude(35.0);
    place.setLongitude(139.0);
    return place;
  }

  @Test
  void addPlace_returnsCachedPlaceWithoutCallingGoogle() {
    Place cached = makePlace("ChIJ-1", "Cached Cafe");
    when(placeRepository.findByGooglePlaceId("ChIJ-1")).thenReturn(Optional.of(cached));

    Place result = placeService.addPlace("ChIJ-1");

    assertEquals("Cached Cafe", result.getName());
    verifyNoInteractions(googlePlacesClient);
  }

  @Test
  void addPlace_fetchesAndPersistsOnCacheMiss() {
    when(placeRepository.findByGooglePlaceId("ChIJ-2")).thenReturn(Optional.empty());
    when(googlePlacesClient.fetchPlaceDetails("ChIJ-2")).thenReturn(
        new GooglePlacesClient.PlaceDetailsResult("Tokyo Tower", "Minato", 35.65, 139.74, "ref", "landmark")
    );
    when(placeRepository.save(any(Place.class))).thenAnswer(inv -> inv.getArgument(0));

    Place result = placeService.addPlace("ChIJ-2");

    assertEquals("ChIJ-2", result.getGooglePlaceId());
    assertEquals("Tokyo Tower", result.getName());
    verify(googlePlacesClient, times(1)).fetchPlaceDetails("ChIJ-2");
    verify(placeRepository, times(1)).save(any(Place.class));
  }

  @Test
  void getPlacesBatch_skipsDbAndGoogleWhenInputIsEmpty() {
    List<Place> result = placeService.getPlacesBatch(Collections.emptyList());

    assertTrue(result.isEmpty());
    verifyNoInteractions(placeRepository);
    verifyNoInteractions(googlePlacesClient);
  }

  @Test
  void getPlacesBatch_queriesOnceForCachedAndGracefullyDegradesOnMissingFailure() {
    Place cached = makePlace("ChIJ-cached", "Cached Spot");
    when(placeRepository.findByGooglePlaceIdIn(List.of("ChIJ-cached", "ChIJ-miss-ok", "ChIJ-miss-fail")))
        .thenReturn(new java.util.ArrayList<>(List.of(cached)));
    when(placeRepository.findByGooglePlaceId("ChIJ-miss-ok")).thenReturn(Optional.empty());
    when(placeRepository.findByGooglePlaceId("ChIJ-miss-fail")).thenReturn(Optional.empty());

    when(googlePlacesClient.fetchPlaceDetails("ChIJ-miss-ok")).thenReturn(
        new GooglePlacesClient.PlaceDetailsResult("Recovered Spot", "Addr", 1.0, 2.0, null, null)
    );
    when(googlePlacesClient.fetchPlaceDetails("ChIJ-miss-fail"))
        .thenThrow(new GooglePlacesApiException("Quota exceeded"));
    when(placeRepository.save(any(Place.class))).thenAnswer(inv -> inv.getArgument(0));

    List<Place> result = placeService.getPlacesBatch(
        List.of("ChIJ-cached", "ChIJ-miss-ok", "ChIJ-miss-fail"));

    // N+1 guard: only 1 batch IN query + 2 individual miss checks, never querying Google for cached ID
    verify(placeRepository, times(1)).findByGooglePlaceIdIn(any());
    verify(googlePlacesClient, times(1)).fetchPlaceDetails("ChIJ-miss-ok");
    verify(googlePlacesClient, times(1)).fetchPlaceDetails("ChIJ-miss-fail");
    assertEquals(2, result.size());
  }
}
