package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.dto.AddDayRequest;
import com.travelbuddy.itineraryservice.dto.AddStopRequest;
import com.travelbuddy.itineraryservice.dto.MoveStopRequest;
import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.dto.SwapDaysRequest;
import com.travelbuddy.itineraryservice.dto.UpdateStopRequest;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.OutdatedSuggestionException;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.Suggestion;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import com.travelbuddy.itineraryservice.model.TripStop;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.repository.SuggestionRepository;
import com.travelbuddy.itineraryservice.repository.TripStopRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Reviewer-side workflow: accept applies a sent suggestion to the itinerary, reject records that it was declined.
 * Anyone who may change the itinerary directly may review, including the suggestion's own author.
 * <p>
 * A suggestion is applied through {@link TimelineService}, the same code path as a direct edit, so it obeys the
 * same rules. The version applied is the SENT one, exactly what the reviewer saw, never the author's newer unsent edits.
 */
@Service
public class SuggestionReviewService {

  private static final Logger log = LoggerFactory.getLogger(SuggestionReviewService.class);

  private final SuggestionRepository suggestionRepository;
  private final ItineraryDayRepository dayRepository;
  private final TripStopRepository stopRepository;
  private final TimelineService timelineService;
  private final AccessGuard accessGuard;
  private final SuggestionStaleness staleness;
  private final ObjectMapper mapper;

  public SuggestionReviewService(SuggestionRepository suggestionRepository,
                                 ItineraryDayRepository dayRepository,
                                 TripStopRepository stopRepository,
                                 TimelineService timelineService,
                                 AccessGuard accessGuard,
                                 SuggestionStaleness staleness,
                                 ObjectMapper mapper) {
    this.suggestionRepository = suggestionRepository;
    this.dayRepository = dayRepository;
    this.stopRepository = stopRepository;
    this.timelineService = timelineService;
    this.accessGuard = accessGuard;
    this.staleness = staleness;
    this.mapper = mapper;
  }

  // ==================== POST /itineraries/suggestions/{id}/accept ====================

  // noRollbackFor: the OUTDATED mark written just before the exception must be committed, not rolled back
  @Transactional(noRollbackFor = OutdatedSuggestionException.class)
  public SuggestionResponse accept(UUID suggestionId, String userId) {
    Suggestion suggestion = lockPending(suggestionId, userId);

    if (staleness.isOutdated(suggestion)) {
      suggestion.setStatus(SuggestionStatus.OUTDATED);
      suggestionRepository.save(suggestion);
      throw new OutdatedSuggestionException("This suggestion is out of date: what it changes was changed or removed");
    }

    apply(suggestion, mapper.readTree(suggestion.getSentContent()), userId);
    resolve(suggestion, SuggestionStatus.ACCEPTED, userId);
    // The itinerary just changed, so other suggestions on the same stop may now be outdated
    staleness.refresh(suggestion.getItineraryId());
    log.info("[acceptSuggestion] <<< suggestionId={}, kind={}, by={}", suggestionId, suggestion.getKind(), userId);
    return toReviewerResponse(suggestion, userId);
  }

  // ==================== POST /itineraries/suggestions/{id}/reject ====================

  @Transactional
  public SuggestionResponse reject(UUID suggestionId, String userId) {
    Suggestion suggestion = lockPending(suggestionId, userId);
    resolve(suggestion, SuggestionStatus.REJECTED, userId);
    log.info("[rejectSuggestion] <<< suggestionId={}, by={}", suggestionId, userId);
    return toReviewerResponse(suggestion, userId);
  }

  // Loads the suggestion under a row lock, checks the reviewer may change the trip, and that it is still pending
  private Suggestion lockPending(UUID suggestionId, String userId) {
    // Concurrency: the row lock is held until this transaction ends, so a second reviewer blocks here and then
    // reads the status the first one wrote: first wins, second is told it is already resolved.
    Suggestion suggestion = suggestionRepository.findByIdForUpdate(suggestionId)
        .orElseThrow(() -> new InvalidRequestException("Suggestion not found: " + suggestionId));
    accessGuard.verifyEditPermission(suggestion.getItineraryId(), userId);
    if (suggestion.getStatus() != SuggestionStatus.PENDING) {
      throw new ConflictException("This suggestion is already " + suggestion.getStatus().name().toLowerCase());
    }
    return suggestion;
  }

  private void resolve(Suggestion suggestion, SuggestionStatus status, String userId) {
    suggestion.setStatus(status);
    suggestion.setResolvedAt(Instant.now());
    suggestion.setResolvedBy(userId);
    suggestionRepository.save(suggestion);
  }

  private SuggestionResponse toReviewerResponse(Suggestion suggestion, String userId) {
    boolean mine = suggestion.getAuthorId().equals(userId);
    SuggestionResponse response = new SuggestionResponse();
    response.setId(suggestion.getId());
    response.setItineraryId(suggestion.getItineraryId());
    response.setAuthorId(suggestion.getAuthorId());
    response.setMine(mine);
    response.setKind(suggestion.getKind());
    response.setTargetId(suggestion.getTargetId());
    response.setStatus(suggestion.getStatus());
    response.setContent(mapper.readTree(suggestion.getSentContent()));
    response.setCreatedAt(suggestion.getCreatedAt());
    response.setUpdatedAt(suggestion.getUpdatedAt());
    response.setSentAt(suggestion.getSentAt());
    response.setResolvedAt(suggestion.getResolvedAt());
    response.setResolvedBy(suggestion.getResolvedBy());
    return response;
  }

  // ==================== Applying ====================

  private void apply(Suggestion suggestion, JsonNode content, String reviewer) {
    UUID tripId = suggestion.getItineraryId();
    switch (suggestion.getKind()) {
      case STOP_CHANGE -> applyStopChange(suggestion.getTargetId(), content, reviewer);
      case NEW_STOP -> timelineService.addStop(suggestion.getTargetId(), toAddStopRequest(content), reviewer);
      case DAY_REMOVE -> timelineService.removeDay(suggestion.getTargetId(), reviewer);
      case NEW_DAY -> {
        LocalDate date = content.hasNonNull("scheduledDate")
            ? LocalDate.parse(content.get("scheduledDate").asString()) : null;
        UUID dayId = timelineService.addDay(tripId, new AddDayRequest(date), reviewer).getId();
        if (content.has("stops")) {
          for (JsonNode stop : content.get("stops")) {
            timelineService.addStop(dayId, toAddStopRequest(stop), reviewer);
          }
        }
      }
      case SWAP_DAYS -> {
        ItineraryDay first = dayRepository.findById(suggestion.getTargetId()).orElseThrow();
        ItineraryDay second = dayRepository.findById(UUID.fromString(content.get("otherDayId").asString())).orElseThrow();
        timelineService.swapDays(tripId, new SwapDaysRequest(first.getDayNumber(), second.getDayNumber()), reviewer);
      }
    }
  }

  private void applyStopChange(UUID stopId, JsonNode content, String reviewer) {
    if (content.path("remove").asBoolean(false)) {
      TripStop stop = stopRepository.findById(stopId).orElseThrow();
      UUID dayId = stop.getItineraryDay().getId();
      int position = stop.getVisitOrder();
      timelineService.removeStop(stopId, reviewer);
      if (content.has("replaceWith")) {
        // The replacement takes the old stop's place in the day, not the end of it
        UUID added = timelineService.addStop(dayId, toAddStopRequest(content.get("replaceWith")), reviewer).getId();
        MoveStopRequest place = new MoveStopRequest();
        place.setTargetDayId(dayId);
        place.setTargetVisitOrder(position);
        timelineService.moveStop(added, place, reviewer);
      }
      return;
    }
    if (content.has("edit")) {
      timelineService.updateStop(stopId, toUpdateStopRequest(content.get("edit")), reviewer);
    }
    if (content.has("move")) {
      MoveStopRequest move = new MoveStopRequest();
      move.setTargetDayId(UUID.fromString(content.get("move").get("dayId").asString()));
      if (content.get("move").hasNonNull("position")) {
        move.setTargetVisitOrder(content.get("move").get("position").asInt());
      }
      timelineService.moveStop(stopId, move, reviewer);
    }
  }

  private AddStopRequest toAddStopRequest(JsonNode stop) {
    AddStopRequest request = new AddStopRequest();
    request.setGooglePlaceId(stop.get("googlePlaceId").asString());
    request.setStopType(StopType.valueOf(stop.get("stopType").asString()));
    request.setArrivalTime(time(stop, "arrivalTime"));
    request.setDepartureTime(time(stop, "departureTime"));
    request.setEstimatedCost(cost(stop));
    request.setUserNotes(stop.hasNonNull("userNotes") ? stop.get("userNotes").asString() : null);
    return request;
  }

  // Only fields present in the suggestion are set; setting one to null clears it (UpdateStopRequest records what was sent)
  private UpdateStopRequest toUpdateStopRequest(JsonNode edit) {
    UpdateStopRequest request = new UpdateStopRequest();
    if (edit.has("arrivalTime")) {
      request.setArrivalTime(time(edit, "arrivalTime"));
    }
    if (edit.has("departureTime")) {
      request.setDepartureTime(time(edit, "departureTime"));
    }
    if (edit.has("estimatedCost")) {
      request.setEstimatedCost(cost(edit));
    }
    if (edit.has("userNotes")) {
      request.setUserNotes(edit.hasNonNull("userNotes") ? edit.get("userNotes").asString() : null);
    }
    if (edit.hasNonNull("stopType")) {
      request.setStopType(StopType.valueOf(edit.get("stopType").asString()));
    }
    return request;
  }

  private LocalTime time(JsonNode node, String field) {
    return node.hasNonNull(field) ? LocalTime.parse(node.get(field).asString()) : null;
  }

  private BigDecimal cost(JsonNode node) {
    return node.hasNonNull("estimatedCost") ? new BigDecimal(node.get("estimatedCost").asString()) : null;
  }
}
