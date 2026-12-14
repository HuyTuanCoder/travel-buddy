package com.travelbuddy.itineraryservice.mapper;

import com.travelbuddy.itineraryservice.dto.*;
import com.travelbuddy.itineraryservice.model.*;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.travelbuddy.location.grpc.PlaceInfo;

@Component
public class ItineraryMapper {

  // --- Request → Entity ---

  // Converts a create request into a fresh Itinerary entity
  public Itinerary toEntity(CreateItineraryRequest request, String ownerId) {
    Itinerary itinerary = new Itinerary();
    itinerary.setOwnerId(ownerId);
    itinerary.setTitle(request.getTitle());
    itinerary.setTimezone(request.getTimezone());
    itinerary.setDestinationName(request.getDestinationName());
    itinerary.setDestinationPlaceId(request.getDestinationPlaceId());
    itinerary.setStartDate(request.getStartDate());
    itinerary.setEndDate(request.getEndDate());
    // status defaults to DRAFT via the entity, createdAt/updatedAt set by @PrePersist
    return itinerary;
  }

  // --- Entity → Response (metadata only, for POST/PUT) ---

  public ItineraryResponse toItineraryResponse(Itinerary itinerary) {
    ItineraryResponse response = new ItineraryResponse();
    response.setId(itinerary.getId());
    response.setOwnerId(itinerary.getOwnerId());
    response.setTitle(itinerary.getTitle());
    response.setStatus(itinerary.getStatus());
    response.setTimezone(itinerary.getTimezone());
    copyDestinationAndDates(itinerary, response);
    response.setCollaborationMode(itinerary.getCollaborationMode());
    response.setCreatedAt(itinerary.getCreatedAt());
    response.setUpdatedAt(itinerary.getUpdatedAt());
    return response;
  }

  // --- Entity → Summary (for GET list, includes the user's role) ---

  public ItinerarySummaryResponse toSummaryResponse(ItineraryMember membership) {
    Itinerary itinerary = membership.getItinerary();
    ItinerarySummaryResponse response = new ItinerarySummaryResponse();
    response.setId(itinerary.getId());
    response.setTitle(itinerary.getTitle());
    response.setStatus(itinerary.getStatus());
    response.setTimezone(itinerary.getTimezone());
    copyDestinationAndDates(itinerary, response);
    response.setCollaborationMode(itinerary.getCollaborationMode());
    response.setRole(membership.getRole());
    response.setArchived(membership.getArchivedAt() != null);
    response.setCreatedAt(itinerary.getCreatedAt());
    return response;
  }

  // --- Entity → Full Detail (for GET /{id}, assembles the entire nested structure) ---

  public ItineraryDetailResponse toDetailResponse(Itinerary itinerary,
                                                   List<ItineraryMember> members,
                                                   List<ItineraryDay> days,
                                                   Map<UUID, List<TripStop>> stopsByDayId,
                                                   Map<String, PlaceInfo> locationData) {
    ItineraryDetailResponse response = new ItineraryDetailResponse();
    response.setId(itinerary.getId());
    response.setOwnerId(itinerary.getOwnerId());
    response.setTitle(itinerary.getTitle());
    response.setStatus(itinerary.getStatus());
    response.setTimezone(itinerary.getTimezone());
    copyDestinationAndDates(itinerary, response);
    response.setCollaborationMode(itinerary.getCollaborationMode());
    response.setCreatedAt(itinerary.getCreatedAt());
    response.setUpdatedAt(itinerary.getUpdatedAt());

    // Map each member entity to its response shape
    response.setMembers(members.stream()
        .map(this::toMemberResponse)
        .collect(Collectors.toList()));

    // Map each day entity, attaching its stops from the pre-grouped map
    response.setDays(days.stream()
        .map(day -> toDayResponse(day, stopsByDayId.getOrDefault(day.getId(), Collections.emptyList()), locationData))
        .collect(Collectors.toList()));

    return response;
  }

  // The three trip responses share these four fields but not a base class
  private void copyDestinationAndDates(Itinerary itinerary, Object response) {
    if (response instanceof ItineraryResponse r) {
      r.setDestinationName(itinerary.getDestinationName());
      r.setDestinationPlaceId(itinerary.getDestinationPlaceId());
      r.setStartDate(itinerary.getStartDate());
      r.setEndDate(itinerary.getEndDate());
    } else if (response instanceof ItinerarySummaryResponse r) {
      r.setDestinationName(itinerary.getDestinationName());
      r.setDestinationPlaceId(itinerary.getDestinationPlaceId());
      r.setStartDate(itinerary.getStartDate());
      r.setEndDate(itinerary.getEndDate());
    } else if (response instanceof ItineraryDetailResponse r) {
      r.setDestinationName(itinerary.getDestinationName());
      r.setDestinationPlaceId(itinerary.getDestinationPlaceId());
      r.setStartDate(itinerary.getStartDate());
      r.setEndDate(itinerary.getEndDate());
    }
  }

  // --- Member / Invitation mappers (public — used by MemberService) ---

  public ItineraryMemberResponse toMemberResponse(ItineraryMember member) {
    ItineraryMemberResponse response = new ItineraryMemberResponse();
    response.setUserId(member.getUserId());
    response.setRole(member.getRole());
    response.setJoinedAt(member.getJoinedAt());
    return response;
  }

  public InvitationResponse toInvitationResponse(ItineraryInvitation invitation) {
    InvitationResponse response = new InvitationResponse();
    response.setId(invitation.getId());
    response.setItineraryId(invitation.getItinerary().getId());
    response.setUserId(invitation.getUserId());
    response.setRole(invitation.getRole());
    response.setInvitedAt(invitation.getInvitedAt());
    return response;
  }

  // --- Day / Stop mappers (public — used by TimelineService) ---

  public ItineraryDayResponse toDayResponse(ItineraryDay day, List<TripStop> stops, Map<String, PlaceInfo> locationData) {
    ItineraryDayResponse response = new ItineraryDayResponse();
    response.setId(day.getId());
    response.setDayNumber(day.getDayNumber());
    response.setScheduledDate(day.getScheduledDate());
    response.setStops(stops.stream()
        .map(stop -> toStopResponse(stop, locationData))
        .collect(Collectors.toList()));
    return response;
  }

  public TripStopResponse toStopResponse(TripStop stop, Map<String, PlaceInfo> locationData) {
    TripStopResponse response = new TripStopResponse();
    response.setId(stop.getId());
    response.setGooglePlaceId(stop.getGooglePlaceId());
    response.setVisitOrder(stop.getVisitOrder());
    response.setArrivalTime(stop.getArrivalTime());
    response.setDepartureTime(stop.getDepartureTime());
    response.setStopType(stop.getStopType());
    response.setEstimatedCost(stop.getEstimatedCost());
    response.setUserNotes(stop.getUserNotes());

    if (stop.getGooglePlaceId() != null && locationData.containsKey(stop.getGooglePlaceId())) {
      PlaceInfo info = locationData.get(stop.getGooglePlaceId());
      response.setLocationName(info.getName());
      response.setAddress(info.getFormattedAddress());
      response.setLatitude(info.getLatitude());
      response.setLongitude(info.getLongitude());
      
      // Basic Google Places Photo URL construction based on reference
      if (!info.getPhotoReference().isEmpty()) {
        response.setImageUrl("https://maps.googleapis.com/maps/api/place/photo?maxwidth=400&photo_reference=" 
            + info.getPhotoReference());
        // Note: The actual request to Google needs the API key, but for frontend it's often 
        // proxied or the key is appended by the frontend if using Places SDK. 
        // For now, we return the raw reference or a constructed URL that frontend will append key to.
      }
    }

    return response;
  }
}
