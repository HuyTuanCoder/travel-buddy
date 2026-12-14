package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.*;
import com.travelbuddy.itineraryservice.exception.DaysHaveStopsException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.*;
import com.travelbuddy.itineraryservice.repository.*;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.location.grpc.PlaceInfo;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ItineraryService {

  private static final Logger log = LoggerFactory.getLogger(ItineraryService.class);

  private final ItineraryRepository itineraryRepository;
  private final ItineraryMemberRepository memberRepository;
  private final ItineraryInvitationRepository invitationRepository;
  private final SuggestionRepository suggestionRepository;
  private final ItineraryDayRepository dayRepository;
  private final TripStopRepository stopRepository;
  private final ItineraryMapper mapper;
  private final AccessGuard accessGuard;
  private final LocationGrpcClient locationGrpcClient;
  private final UserDirectory userDirectory;

  public ItineraryService(ItineraryRepository itineraryRepository,
                          ItineraryMemberRepository memberRepository,
                          ItineraryInvitationRepository invitationRepository,
                          SuggestionRepository suggestionRepository,
                          ItineraryDayRepository dayRepository,
                          TripStopRepository stopRepository,
                          ItineraryMapper mapper,
                          AccessGuard accessGuard,
                          LocationGrpcClient locationGrpcClient,
                          UserDirectory userDirectory) {
    this.itineraryRepository = itineraryRepository;
    this.memberRepository = memberRepository;
    this.invitationRepository = invitationRepository;
    this.suggestionRepository = suggestionRepository;
    this.dayRepository = dayRepository;
    this.stopRepository = stopRepository;
    this.mapper = mapper;
    this.accessGuard = accessGuard;
    this.locationGrpcClient = locationGrpcClient;
    this.userDirectory = userDirectory;
  }

  // ==================== POST /itineraries ====================

  @Transactional
  public ItineraryResponse createItinerary(CreateItineraryRequest request, String userId) {
    log.info("[createItinerary] >>> Input: {}, userId={}", request, userId);

    // 0. Check the dates and destination before anything is written
    int dayCount = TripRange.validatedDayCount(request.getStartDate(), request.getEndDate());
    requireNameWithPlaceId(request.getDestinationName(), request.getDestinationPlaceId());

    // 1. Map the request to a new itinerary entity and persist it
    Itinerary itinerary = mapper.toEntity(request, userId);
    Itinerary savedItinerary = itineraryRepository.save(itinerary);

    // 2. Auto-add the creator as an OWNER member (row existence = confirmed member)
    ItineraryMember ownerMember = new ItineraryMember();
    ownerMember.setItinerary(savedItinerary);
    ownerMember.setUserId(userId);
    ownerMember.setRole(MemberRole.OWNER);
    // joinedAt set automatically by @PrePersist
    memberRepository.save(ownerMember);

    // 2b. A trip with dates starts with one dated day per date
    appendDays(savedItinerary, 0, 0, dayCount, request.getStartDate());

    // 3. Map to response and return
    ItineraryResponse response = mapper.toItineraryResponse(savedItinerary);
    log.info("[createItinerary] <<< Output: {}", response);
    return response;
  }

  // ==================== GET /itineraries ====================

  public List<ItinerarySummaryResponse> listItineraries(String userId) {
    log.info("[listItineraries] >>> Input: userId={}", userId);

    // Fetch all trips the user belongs to, with itinerary data eagerly loaded via JOIN FETCH
    // No status filter needed — if a row exists in the member table, they're confirmed
    List<ItineraryMember> memberships = memberRepository.findByUserIdWithItinerary(userId);

    // Map each membership to a summary card (itinerary metadata + user's role)
    List<ItinerarySummaryResponse> responses = memberships.stream()
        .map(mapper::toSummaryResponse)
        .collect(Collectors.toList());

    log.info("[listItineraries] <<< Output: {} itineraries found", responses.size());
    return responses;
  }

  // ==================== GET /itineraries/{id} ====================

  public ItineraryDetailResponse getItineraryDetail(UUID itineraryId, String userId) {
    log.info("[getItineraryDetail] >>> Input: itineraryId={}, userId={}", itineraryId, userId);

    // 1. Verify the itinerary exists
    Itinerary itinerary = accessGuard.findItinerary(itineraryId);

    // 2. Verify the user is a member of this trip (any role can view)
    accessGuard.verifyMembership(itineraryId, userId);

    // 3. Fetch all related data
    List<ItineraryMember> members = memberRepository.findByItineraryId(itineraryId);
    List<ItineraryDay> days = dayRepository.findByItineraryIdOrderByDayNumberAsc(itineraryId);

    // 4. Batch-fetch all stops for all days in one query, then group by day ID
    List<UUID> dayIds = days.stream().map(ItineraryDay::getId).collect(Collectors.toList());
    Map<UUID, List<TripStop>> stopsByDayId = dayIds.isEmpty()
        ? Map.of()
        : stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(dayIds).stream()
            .collect(Collectors.groupingBy(stop -> stop.getItineraryDay().getId()));

    // 5. Extract all unique googlePlaceIds from the stops and fetch location data
    List<String> googlePlaceIds = stopsByDayId.values().stream()
        .flatMap(List::stream)
        .map(TripStop::getGooglePlaceId)
        .filter(id -> id != null && !id.isEmpty())
        .distinct()
        .collect(Collectors.toList());

    Map<String, PlaceInfo> locationData = locationGrpcClient.fetchPlaces(googlePlaceIds);

    // 6. Assemble the full nested response, injecting location data into stops
    ItineraryDetailResponse response = mapper.toDetailResponse(itinerary, members, days, stopsByDayId, locationData);
    // Names come from user-service in one call; a failed lookup leaves them null and the page shows ids
    Map<String, UserDirectory.Person> people = userDirectory.peopleById(
        members.stream().map(ItineraryMember::getUserId).toList());
    response.getMembers().forEach(m -> MemberService.nameMember(m, people.get(m.getUserId())));
    members.stream()
        .filter(member -> member.getUserId().equals(userId))
        .findFirst()
        .ifPresent(member -> {
          response.setRole(member.getRole());
          response.setArchived(member.getArchivedAt() != null);
        });
    log.info("[getItineraryDetail] <<< Output: {}", response);
    return response;
  }

  // ==================== PUT /itineraries/{id}/archive ====================

  /**
   * Hides or restores a trip for the caller only. Any member may, viewers included: it changes nothing about
   * the trip itself. Archiving twice keeps the first timestamp, so the call is safe to repeat.
   */
  @Transactional
  public void setArchived(UUID itineraryId, String userId, boolean archived) {
    log.info("[setArchived] >>> Input: itineraryId={}, userId={}, archived={}", itineraryId, userId, archived);
    accessGuard.verifyItineraryExists(itineraryId);
    ItineraryMember member = accessGuard.verifyMembership(itineraryId, userId);
    if (archived && member.getArchivedAt() == null) {
      member.setArchivedAt(Instant.now());
    } else if (!archived) {
      member.setArchivedAt(null);
    }
  }

  // ==================== GET /itineraries/{id}/membership ====================

  // The caller's role on this trip: 404 if the trip is missing, 403 if the caller is not a member.
  // Other services ask this instead of reading the itinerary schema.
  public MemberRole membershipRole(UUID itineraryId, String userId) {
    accessGuard.verifyItineraryExists(itineraryId);
    return accessGuard.verifyMembership(itineraryId, userId).getRole();
  }

  // ==================== PUT /itineraries/{id} ====================

  @Transactional
  public ItineraryResponse updateItinerary(UUID itineraryId, UpdateItineraryRequest request, String userId) {
    log.info("[updateItinerary] >>> Input: itineraryId={}, {}, userId={}", itineraryId, request, userId);

    // 1. Verify the itinerary exists
    Itinerary itinerary = accessGuard.findItinerary(itineraryId);

    // 2. Verify the user has OWNER or EDITOR role
    accessGuard.verifyEditPermission(itineraryId, userId);

    // Changing who may edit directly is the owner's decision, not an editor's
    if (request.getCollaborationMode() != null) {
      accessGuard.verifyOwnership(itineraryId, userId);
      itinerary.setCollaborationMode(request.getCollaborationMode());
    }

    // Where the trip goes and when is the owner's decision. Everything is checked before anything changes.
    boolean movesDates = request.getStartDate() != null || request.getEndDate() != null;
    if (movesDates || request.getDestinationName() != null || request.getDestinationPlaceId() != null) {
      accessGuard.verifyOwnership(itineraryId, userId);
    }
    int newDayCount = TripRange.validatedDayCount(request.getStartDate(), request.getEndDate());
    requireNameWithPlaceId(
        request.getDestinationName() != null ? request.getDestinationName() : itinerary.getDestinationName(),
        request.getDestinationPlaceId() != null ? request.getDestinationPlaceId() : itinerary.getDestinationPlaceId());
    if (movesDates) {
      redateDays(itinerary, newDayCount, request.getStartDate(), Boolean.TRUE.equals(request.getConfirmRemoveDays()));
      itinerary.setStartDate(request.getStartDate());
      itinerary.setEndDate(request.getEndDate());
    }
    if (request.getDestinationName() != null) {
      itinerary.setDestinationName(request.getDestinationName());
    }
    if (request.getDestinationPlaceId() != null) {
      itinerary.setDestinationPlaceId(request.getDestinationPlaceId());
    }

    // 3. Apply only the non-null fields from the request (partial update)
    if (request.getTitle() != null) {
      itinerary.setTitle(request.getTitle());
    }
    if (request.getTimezone() != null) {
      itinerary.setTimezone(request.getTimezone());
    }
    if (request.getStatus() != null) {
      itinerary.setStatus(request.getStatus());
    }

    // 4. Save and return — @PreUpdate handles updatedAt timestamp
    Itinerary updatedItinerary = itineraryRepository.save(itinerary);
    ItineraryResponse response = mapper.toItineraryResponse(updatedItinerary);
    log.info("[updateItinerary] <<< Output: {}", response);
    return response;
  }

  // ==================== trip dates ====================

  /** A place id with no name would show as an empty destination. */
  private static void requireNameWithPlaceId(String name, String placeId) {
    if (placeId != null && !placeId.isBlank() && (name == null || name.isBlank())) {
      throw new InvalidRequestException("A destination needs a name");
    }
  }

  /**
   * Makes the trip's days match a new date range. The days keep their order: the first day gets the start
   * date, the next the day after, and so on. A longer range appends empty days; a shorter one removes the
   * last days, but only empty ones unless the caller confirmed.
   *
   * <p>Removing and appending never happen in one call, so the unique (trip, day number) index is never
   * hit by an insert that Hibernate flushes before the matching delete.
   */
  private void redateDays(Itinerary itinerary, int newDayCount, LocalDate start, boolean confirmRemoval) {
    List<ItineraryDay> days = dayRepository.findByItineraryIdOrderByDayNumberAsc(itinerary.getId());
    int kept = Math.min(newDayCount, days.size());

    List<ItineraryDay> removed = days.subList(kept, days.size());
    if (!removed.isEmpty()) {
      List<UUID> removedIds = removed.stream().map(ItineraryDay::getId).toList();
      List<TripStop> removedStops = stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(removedIds);
      Set<UUID> withStops = removedStops.stream()
          .map(stop -> stop.getItineraryDay().getId())
          .collect(Collectors.toSet());
      if (!withStops.isEmpty() && !confirmRemoval) {
        throw new DaysHaveStopsException(removed.stream()
            .filter(day -> withStops.contains(day.getId()))
            .map(ItineraryDay::getDayNumber)
            .toList());
      }
      // Delete the loaded stop entities, not a bulk query: the stops are already in this session, and
      // leaving them there while their day is deleted would fail at flush. Stops first, then days.
      stopRepository.deleteAll(removedStops);
      dayRepository.deleteAll(new ArrayList<>(removed));
    }

    for (int i = 0; i < kept; i++) {
      days.get(i).setScheduledDate(start.plusDays(i));
    }
    int lastKeptNumber = kept == 0 ? 0 : days.get(kept - 1).getDayNumber();
    appendDays(itinerary, kept, lastKeptNumber, newDayCount, start);
  }

  /** Adds empty dated days for positions from..to-1, numbered after lastNumber. Does nothing when from >= to. */
  private void appendDays(Itinerary itinerary, int from, int lastNumber, int to, LocalDate start) {
    for (int i = from; i < to; i++) {
      ItineraryDay day = new ItineraryDay();
      day.setItinerary(itinerary);
      day.setDayNumber(lastNumber + (i - from) + 1);
      day.setScheduledDate(start.plusDays(i));
      dayRepository.save(day);
    }
  }

  // ==================== BATCH UPDATE /itineraries/{id}/batch-update ====================

  @Transactional
  public ItineraryDetailResponse batchUpdateItinerary(UUID itineraryId, BatchUpdateItineraryRequest request, String userId) {
    log.info("[batchUpdateItinerary] >>> Input: itineraryId={}, userId={}", itineraryId, userId);

    Itinerary itinerary = accessGuard.findItinerary(itineraryId);
    accessGuard.verifyEditPermission(itineraryId, userId);

    List<ItineraryDay> existingDays = dayRepository.findByItineraryIdOrderByDayNumberAsc(itineraryId);
    Map<UUID, ItineraryDay> dayMap = existingDays.stream()
        .collect(Collectors.toMap(ItineraryDay::getId, day -> day));

    // 1. Gather all incoming day UUIDs
    List<UUID> incomingDayIds = request.getDays().stream()
        .map(req -> {
            try { return UUID.fromString(req.getId()); }
            catch (Exception e) { return null; }
        })
        .filter(id -> id != null)
        .collect(Collectors.toList());

    // 2. Process incoming days (offset ALL existing days temporarily to avoid UNIQUE(itinerary_id, day_number)
    // collisions; days missing from the payload are deleted last, after their stops have moved or gone)
    Map<String, ItineraryDay> processedDays = new java.util.HashMap<>();
    int tempOffset = -1;
    for (ItineraryDay existingDay : existingDays) {
      existingDay.setDayNumber(tempOffset--);
      dayRepository.saveAndFlush(existingDay);
    }

    for (int i = 0; i < request.getDays().size(); i++) {
        BatchUpdateDayRequest dayReq = request.getDays().get(i);
        UUID dayId = null;
        try { dayId = UUID.fromString(dayReq.getId()); }
        catch (Exception e) { }
        
        ItineraryDay dayToSave;
        if (dayId != null && dayMap.containsKey(dayId)) {
            dayToSave = dayMap.get(dayId);
        } else {
            dayToSave = new ItineraryDay();
            dayToSave.setItinerary(itinerary);
        }
        
        // Use provided dayNumber, fallback to index + 1
        int dayNumber = dayReq.getDayNumber() != null ? dayReq.getDayNumber() : (i + 1);
        dayToSave.setDayNumber(dayNumber);
        if (dayReq.getScheduledDate() != null) {
            dayToSave.setScheduledDate(dayReq.getScheduledDate());
        }
        dayToSave = dayRepository.save(dayToSave);
        processedDays.put(dayReq.getId(), dayToSave);
    }
    
    // 4. Gather all valid incoming stop UUIDs across ALL days
    List<UUID> incomingStopIds = new java.util.ArrayList<>();
    for (BatchUpdateDayRequest dayReq : request.getDays()) {
        for (BatchUpdateStopRequest stopReq : dayReq.getStops()) {
            try { incomingStopIds.add(UUID.fromString(stopReq.getId())); }
            catch (Exception e) { }
        }
    }
    
    // 5. Delete existing stops not in payload anywhere
    // Fetch remaining days from DB just to be safe
    List<ItineraryDay> remainingDays = dayRepository.findByItineraryIdOrderByDayNumberAsc(itineraryId);
    for (ItineraryDay d : remainingDays) {
        List<TripStop> dayStops = stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(d.getId());
        for (TripStop stop : dayStops) {
            if (!incomingStopIds.contains(stop.getId())) {
                stopRepository.delete(stop);
            }
        }
    }

    // 6. Process incoming stops
    for (BatchUpdateDayRequest dayReq : request.getDays()) {
        ItineraryDay day = processedDays.get(dayReq.getId());
        if (day == null) continue;
        
        // We load existing stops for this day in case we need to update them
        List<TripStop> existingStops = stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(day.getId());
        Map<UUID, TripStop> existingStopMap = existingStops.stream()
            .collect(Collectors.toMap(TripStop::getId, stop -> stop));
            
        // Standardize 1-based visitOrder matching TimelineService.addStop and reorderStops
        int visitOrder = 1;
        for (BatchUpdateStopRequest stopReq : dayReq.getStops()) {
            UUID stopId = null;
            try { stopId = UUID.fromString(stopReq.getId()); }
            catch (Exception e) { }
            
            TripStop stopToSave;
            if (stopId != null && existingStopMap.containsKey(stopId)) {
                stopToSave = existingStopMap.get(stopId);
            } else if (stopId != null) {
                // Stop might have been moved from another day in THIS itinerary; verify ownership to prevent cross-trip IDOR
                java.util.Optional<TripStop> foundOpt = stopRepository.findById(stopId);
                if (foundOpt.isPresent()) {
                    TripStop found = foundOpt.get();
                    if (!found.getItineraryDay().getItinerary().getId().equals(itineraryId)) {
                        throw new AccessDeniedException(
                            "Stop " + stopId + " does not belong to itinerary " + itineraryId);
                    }
                    stopToSave = found;
                } else {
                    stopToSave = new TripStop();
                }
            } else {
                stopToSave = new TripStop();
            }
            
            stopToSave.setItineraryDay(day); // Re-parent if moved
            
            if (stopReq.getGooglePlaceId() == null || stopReq.getGooglePlaceId().isBlank()) {
                throw new IllegalArgumentException("googlePlaceId is required for all stops");
            }
            stopToSave.setGooglePlaceId(stopReq.getGooglePlaceId());
            stopToSave.setStopType(stopReq.getStopType());
            stopToSave.setVisitOrder(visitOrder++);
            stopToSave.setUserNotes(stopReq.getUserNotes());
            stopToSave.setArrivalTime(stopReq.getArrivalTime());
            stopToSave.setDepartureTime(stopReq.getDepartureTime());
            stopToSave.setEstimatedCost(stopReq.getEstimatedCost());
            
            stopRepository.save(stopToSave);
        }
    }

    // 7. Delete existing days not in payload. Hibernate flushes updates before deletes, and deletes in the
    // order requested, so no stop still points at these days by the time they are removed.
    for (ItineraryDay existingDay : existingDays) {
        if (!incomingDayIds.contains(existingDay.getId())) {
            dayRepository.delete(existingDay);
        }
    }

    log.info("[batchUpdateItinerary] <<< Output: successfully reconciled itinerary {}", itineraryId);
    return getItineraryDetail(itineraryId, userId);
  }

  // ==================== DELETE /itineraries/{id} ====================

  @Transactional
  public void deleteItinerary(UUID itineraryId, String userId) {
    log.info("[deleteItinerary] >>> Input: itineraryId={}, userId={}", itineraryId, userId);

    // 1. Verify the itinerary exists
    Itinerary itinerary = accessGuard.findItinerary(itineraryId);

    // 2. Verify the user is the OWNER — only owners can delete a trip
    accessGuard.verifyOwnership(itineraryId, userId);

    // 3. Cascade delete in order: stops → days → suggestions → invitations → members → itinerary
    List<ItineraryDay> days = dayRepository.findByItineraryIdOrderByDayNumberAsc(itineraryId);
    List<UUID> dayIds = days.stream().map(ItineraryDay::getId).collect(Collectors.toList());

    if (!dayIds.isEmpty()) {
      stopRepository.deleteByDayIds(dayIds);
    }
    dayRepository.deleteByItineraryId(itineraryId);
    suggestionRepository.deleteByItineraryId(itineraryId);
    invitationRepository.deleteByItineraryId(itineraryId);
    memberRepository.deleteByItineraryId(itineraryId);
    itineraryRepository.delete(itinerary);

    log.info("[deleteItinerary] <<< Output: itinerary {} deleted successfully", itineraryId);
  }

}
