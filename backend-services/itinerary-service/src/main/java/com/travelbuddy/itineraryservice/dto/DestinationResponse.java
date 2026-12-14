package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.ItineraryStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One place the caller has a trip to, with every such trip. latitude, longitude and country are null when the
 * location service could not say; the place still lists, it just cannot be pinned on a map.
 */
public record DestinationResponse(
    String placeId,
    String name,
    String country,
    Double latitude,
    Double longitude,
    List<Trip> trips) {

  /** A trip to this place, as much as the list needs to show and open it. */
  public record Trip(UUID id, String title, ItineraryStatus status, LocalDate startDate, LocalDate endDate) {}
}
