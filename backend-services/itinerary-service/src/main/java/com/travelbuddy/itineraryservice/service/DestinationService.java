package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.dto.DestinationResponse;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.repository.ItineraryMemberRepository;
import com.travelbuddy.location.grpc.PlaceInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The places a person has trips to: their trips grouped by destination, with coordinates for a map.
 * Derived on every call from the trips they belong to; nothing is stored. Cancelled trips are left out (the
 * trip did not happen), archived ones stay (archiving only tidies a list).
 */
@Service
public class DestinationService {

  private final ItineraryMemberRepository memberRepository;
  private final LocationGrpcClient locationGrpcClient;

  public DestinationService(ItineraryMemberRepository memberRepository, LocationGrpcClient locationGrpcClient) {
    this.memberRepository = memberRepository;
    this.locationGrpcClient = locationGrpcClient;
  }

  @Transactional(readOnly = true)
  public List<DestinationResponse> listDestinations(String userId) {
    // Newest trip first, undated ones last, so the first trip of a group names the place
    Comparator<Itinerary> newestFirst = Comparator
        .comparing(Itinerary::getStartDate, Comparator.nullsLast(Comparator.<LocalDate>reverseOrder()))
        .thenComparing(Itinerary::getCreatedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()));

    Map<String, List<Itinerary>> byPlace = new LinkedHashMap<>();
    memberRepository.findByUserIdWithItinerary(userId).stream()
        .map(ItineraryMember::getItinerary)
        .filter(trip -> trip.getDestinationPlaceId() != null && !trip.getDestinationPlaceId().isBlank())
        .filter(trip -> trip.getStatus() != ItineraryStatus.CANCELLED)
        .sorted(newestFirst)
        .forEach(trip -> byPlace.computeIfAbsent(trip.getDestinationPlaceId(), id -> new ArrayList<>()).add(trip));
    if (byPlace.isEmpty()) {
      return List.of();
    }

    // One batch call for every place; an empty answer (service down) leaves the places without coordinates
    Map<String, PlaceInfo> places = locationGrpcClient.fetchPlaces(new ArrayList<>(byPlace.keySet()));

    return byPlace.entrySet().stream()
        .map(entry -> toResponse(entry.getKey(), entry.getValue(), places.get(entry.getKey())))
        .toList();
  }

  private static DestinationResponse toResponse(String placeId, List<Itinerary> trips, PlaceInfo place) {
    String name = trips.get(0).getDestinationName();
    boolean located = place != null && !(place.getLatitude() == 0 && place.getLongitude() == 0);
    return new DestinationResponse(
        placeId,
        name != null && !name.isBlank() ? name : place != null ? place.getName() : placeId,
        place == null ? null : countryOf(place.getFormattedAddress()),
        located ? place.getLatitude() : null,
        located ? place.getLongitude() : null,
        trips.stream()
            .map(t -> new DestinationResponse.Trip(t.getId(), t.getTitle(), t.getStatus(), t.getStartDate(), t.getEndDate()))
            .toList());
  }

  /** The last part of a formatted address ("Kyoto, Japan" gives "Japan"), or null when there is none. */
  static String countryOf(String formattedAddress) {
    if (formattedAddress == null || formattedAddress.isBlank()) {
      return null;
    }
    String[] parts = formattedAddress.split(",");
    String last = parts[parts.length - 1].trim();
    return last.isEmpty() ? null : last;
  }
}
