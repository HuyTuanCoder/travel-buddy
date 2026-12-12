package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.dto.UpsertSuggestionRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.Suggestion;
import com.travelbuddy.itineraryservice.model.SuggestionKind;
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
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Author-side workflow for suggestions: make a change (saved as it is made), send, discard, withdraw, delete,
 * and list what a caller may see. Accepting and rejecting live elsewhere.
 * <p>
 * Visibility: an author sees all of their own suggestions. Everyone else sees only what was sent
 * (their {@code sentContent}), never someone's unsent work.
 */
@Service
public class SuggestionService {

  private static final Logger log = LoggerFactory.getLogger(SuggestionService.class);

  private static final Set<SuggestionStatus> LIVE = EnumSet.of(SuggestionStatus.UNSENT, SuggestionStatus.PENDING);
  private static final List<String> EDITABLE_STOP_FIELDS =
      List.of("arrivalTime", "departureTime", "estimatedCost", "userNotes", "stopType");

  private final SuggestionRepository suggestionRepository;
  private final ItineraryDayRepository dayRepository;
  private final TripStopRepository stopRepository;
  private final AccessGuard accessGuard;
  private final SuggestionStaleness staleness;
  private final ObjectMapper mapper;
  private final UserDirectory userDirectory;

  public SuggestionService(SuggestionRepository suggestionRepository,
                           ItineraryDayRepository dayRepository,
                           TripStopRepository stopRepository,
                           AccessGuard accessGuard,
                           SuggestionStaleness staleness,
                           ObjectMapper mapper,
                           UserDirectory userDirectory) {
    this.suggestionRepository = suggestionRepository;
    this.dayRepository = dayRepository;
    this.stopRepository = stopRepository;
    this.accessGuard = accessGuard;
    this.staleness = staleness;
    this.mapper = mapper;
    this.userDirectory = userDirectory;
  }

  // ==================== GET /itineraries/{id}/suggestions ====================

  // Not read-only: listing first marks suggestions whose target changed as OUTDATED, and saves that
  @Transactional
  public List<SuggestionResponse> list(UUID itineraryId, String userId) {
    accessGuard.verifyMembership(itineraryId, userId);
    staleness.refresh(itineraryId);
    List<SuggestionResponse> visible = new ArrayList<>();
    for (Suggestion suggestion : suggestionRepository.findByItineraryIdOrderByCreatedAtAsc(itineraryId)) {
      boolean mine = suggestion.getAuthorId().equals(userId);
      // Someone else's work that was never sent stays private to them
      if (mine || suggestion.getSentContent() != null) {
        visible.add(toResponse(suggestion, mine));
      }
    }
    // Author names come from user-service in one call; a failed lookup leaves them null
    Map<String, UserDirectory.Person> people =
        userDirectory.peopleById(visible.stream().map(SuggestionResponse::getAuthorId).distinct().toList());
    visible.forEach(s -> {
      UserDirectory.Person author = people.get(s.getAuthorId());
      if (author != null) {
        s.setAuthorName(author.displayName());
      }
    });
    return visible;
  }

  // ==================== POST /itineraries/{id}/suggestions ====================

  @Transactional
  public SuggestionResponse upsert(UUID itineraryId, UpsertSuggestionRequest request, String userId) {
    log.info("[upsertSuggestion] >>> itineraryId={}, kind={}, targetId={}, userId={}",
        itineraryId, request.getKind(), request.getTargetId(), userId);
    accessGuard.verifySuggestPermission(itineraryId, userId);

    SuggestionKind kind = request.getKind();
    validate(itineraryId, kind, request.getTargetId(), request.getContent());
    String content = request.getContent().toString();

    Suggestion suggestion = findLiveToUpdate(itineraryId, request, userId);
    if (suggestion == null) {
      suggestion = new Suggestion();
      suggestion.setItineraryId(itineraryId);
      suggestion.setAuthorId(userId);
      suggestion.setKind(kind);
      suggestion.setTargetId(request.getTargetId());
      suggestion.setStatus(SuggestionStatus.UNSENT);
    }
    // A sent suggestion stays PENDING with its sent version intact: the new content waits for the next Send.
    // Its base stays too, because it guards the sent version that reviewers can accept; Send refreshes it.
    suggestion.setContent(content);
    if (suggestion.getStatus() == SuggestionStatus.UNSENT) {
      suggestion.setBase(snapshotBase(itineraryId, kind, request.getTargetId(), request.getContent()));
    }
    return toResponse(suggestionRepository.save(suggestion), true);
  }

  private Suggestion findLiveToUpdate(UUID itineraryId, UpsertSuggestionRequest request, String userId) {
    if (request.getId() != null) {
      Suggestion existing = suggestionRepository.findById(request.getId())
          .orElseThrow(() -> new InvalidRequestException("Suggestion not found: " + request.getId()));
      if (!existing.getItineraryId().equals(itineraryId) || !existing.getAuthorId().equals(userId)) {
        throw new AccessDeniedException("Not your suggestion: " + request.getId());
      }
      if (!LIVE.contains(existing.getStatus()) || existing.getKind() != request.getKind()
          || !java.util.Objects.equals(existing.getTargetId(), request.getTargetId())) {
        throw new ConflictException("This suggestion can no longer be changed that way");
      }
      return existing;
    }
    // New stops and days are always new suggestions; a change to an existing stop or day is one per person
    if (request.getKind() == SuggestionKind.NEW_STOP || request.getKind() == SuggestionKind.NEW_DAY) {
      return null;
    }
    return suggestionRepository
        .findFirstByItineraryIdAndAuthorIdAndKindAndTargetIdAndStatusIn(
            itineraryId, userId, request.getKind(), request.getTargetId(), LIVE)
        .orElse(null);
  }

  // ==================== POST /itineraries/{id}/suggestions/send ====================

  /** Publishes every suggestion of the caller that is unsent or has unsent changes. */
  @Transactional
  public List<SuggestionResponse> send(UUID itineraryId, String userId) {
    accessGuard.verifySuggestPermission(itineraryId, userId);
    List<SuggestionResponse> sent = new ArrayList<>();
    for (Suggestion suggestion : suggestionRepository.findByItineraryIdAndAuthorIdAndStatusIn(
        itineraryId, userId, LIVE)) {
      if (suggestion.getContent().equals(suggestion.getSentContent())) {
        continue; // already sent and unchanged
      }
      try {
        JsonNode content = mapper.readTree(suggestion.getContent());
        suggestion.setBase(snapshotBase(itineraryId, suggestion.getKind(), suggestion.getTargetId(), content));
      } catch (InvalidRequestException targetGone) {
        // What it was about no longer exists, so there is nothing to send
        suggestion.setStatus(SuggestionStatus.OUTDATED);
        suggestionRepository.save(suggestion);
        continue;
      }
      suggestion.setSentContent(suggestion.getContent());
      suggestion.setStatus(SuggestionStatus.PENDING);
      suggestion.setSentAt(Instant.now());
      sent.add(toResponse(suggestionRepository.save(suggestion), true));
    }
    log.info("[sendSuggestions] <<< itineraryId={}, userId={}, sent={}", itineraryId, userId, sent.size());
    return sent;
  }

  // ==================== DELETE /itineraries/{id}/suggestions/unsent ====================

  /** Drops all unsent suggestions and rolls sent ones back to the version others see. */
  @Transactional
  public void discardAllUnsent(UUID itineraryId, String userId) {
    accessGuard.verifySuggestPermission(itineraryId, userId);
    for (Suggestion suggestion : suggestionRepository.findByItineraryIdAndAuthorIdAndStatusIn(
        itineraryId, userId, LIVE)) {
      if (suggestion.getStatus() == SuggestionStatus.UNSENT) {
        suggestionRepository.delete(suggestion);
      } else {
        suggestion.setContent(suggestion.getSentContent());
        suggestionRepository.save(suggestion);
      }
    }
  }

  // ==================== POST /itineraries/suggestions/{id}/withdraw ====================

  /** Takes a sent suggestion back to unsent: hidden from everyone but its author again. */
  @Transactional
  public SuggestionResponse withdraw(UUID suggestionId, String userId) {
    Suggestion suggestion = findOwn(suggestionId, userId);
    if (suggestion.getStatus() != SuggestionStatus.PENDING) {
      throw new ConflictException("Only a sent suggestion can be withdrawn");
    }
    suggestion.setStatus(SuggestionStatus.UNSENT);
    suggestion.setSentContent(null);
    suggestion.setSentAt(null);
    return toResponse(suggestionRepository.save(suggestion), true);
  }

  // ==================== DELETE /itineraries/suggestions/{id} ====================

  /** Deletes one unsent suggestion. A sent one must be withdrawn first. */
  @Transactional
  public void delete(UUID suggestionId, String userId) {
    Suggestion suggestion = findOwn(suggestionId, userId);
    if (suggestion.getStatus() != SuggestionStatus.UNSENT) {
      throw new ConflictException("Withdraw a sent suggestion before deleting it");
    }
    suggestionRepository.delete(suggestion);
  }

  private Suggestion findOwn(UUID suggestionId, String userId) {
    Suggestion suggestion = suggestionRepository.findById(suggestionId)
        .orElseThrow(() -> new InvalidRequestException("Suggestion not found: " + suggestionId));
    accessGuard.verifySuggestPermission(suggestion.getItineraryId(), userId);
    if (!suggestion.getAuthorId().equals(userId)) {
      throw new AccessDeniedException("Not your suggestion: " + suggestionId);
    }
    return suggestion;
  }

  // ==================== Validation ====================

  private void validate(UUID itineraryId, SuggestionKind kind, UUID targetId, JsonNode content) {
    if (!content.isObject()) {
      throw new InvalidRequestException("content must be a JSON object");
    }
    switch (kind) {
      case STOP_CHANGE -> {
        requireTarget(targetId, kind);
        requireStop(itineraryId, targetId);
        boolean remove = content.path("remove").asBoolean(false);
        boolean hasEdit = content.has("edit");
        boolean hasMove = content.has("move");
        if (!remove && !hasEdit && !hasMove) {
          throw new InvalidRequestException("A stop change needs edit, move or remove");
        }
        if (remove && (hasEdit || hasMove)) {
          throw new InvalidRequestException("A removed stop cannot also be edited or moved");
        }
        if (content.has("replaceWith") && !remove) {
          throw new InvalidRequestException("replaceWith needs remove: true");
        }
        if (hasEdit) {
          validateStopFields(content.get("edit"), false);
        }
        if (hasMove) {
          JsonNode move = content.get("move");
          requireDay(itineraryId, parseUuid(move.path("dayId").asString(null), "move.dayId"));
        }
        if (content.has("replaceWith")) {
          validateStopFields(content.get("replaceWith"), true);
        }
      }
      case NEW_STOP -> {
        requireTarget(targetId, kind);
        requireDay(itineraryId, targetId);
        validateStopFields(content, true);
      }
      case DAY_REMOVE -> {
        requireTarget(targetId, kind);
        requireDay(itineraryId, targetId);
        if (!content.path("remove").asBoolean(false)) {
          throw new InvalidRequestException("A day removal needs remove: true");
        }
      }
      case NEW_DAY -> {
        if (targetId != null) {
          throw new InvalidRequestException("A new day has no target");
        }
        if (content.has("scheduledDate") && !content.get("scheduledDate").isNull()) {
          parseDate(content.get("scheduledDate").asString(null));
        }
        if (content.has("stops")) {
          if (!content.get("stops").isArray()) {
            throw new InvalidRequestException("stops must be a list");
          }
          for (JsonNode stop : content.get("stops")) {
            validateStopFields(stop, true);
          }
        }
      }
      case SWAP_DAYS -> {
        requireTarget(targetId, kind);
        requireDay(itineraryId, targetId);
        UUID other = parseUuid(content.path("otherDayId").asString(null), "otherDayId");
        requireDay(itineraryId, other);
        if (other.equals(targetId)) {
          throw new InvalidRequestException("A day cannot be swapped with itself");
        }
      }
    }
  }

  // Checks the stop fields a suggestion may carry. With full=true the place and type are required (a new stop)
  private void validateStopFields(JsonNode fields, boolean full) {
    if (fields == null || !fields.isObject()) {
      throw new InvalidRequestException("Stop details must be a JSON object");
    }
    if (full) {
      String placeId = fields.path("googlePlaceId").asString(null);
      if (placeId == null || placeId.isBlank()) {
        throw new InvalidRequestException("googlePlaceId is required for a new stop");
      }
      if (!fields.has("stopType")) {
        throw new InvalidRequestException("stopType is required for a new stop");
      }
    }
    for (String field : EDITABLE_STOP_FIELDS) {
      JsonNode value = fields.get(field);
      if (value == null || value.isNull()) {
        continue; // absent, or null meaning "clear it"
      }
      try {
        switch (field) {
          case "arrivalTime", "departureTime" -> LocalTime.parse(value.asString(""));
          case "estimatedCost" -> new BigDecimal(value.asString(""));
          case "stopType" -> StopType.valueOf(value.asString(""));
          default -> { }
        }
      } catch (RuntimeException e) {
        throw new InvalidRequestException("Invalid value for " + field + ": " + value);
      }
    }
  }

  private void requireTarget(UUID targetId, SuggestionKind kind) {
    if (targetId == null) {
      throw new InvalidRequestException(kind + " needs a targetId");
    }
  }

  // The stop must belong to THIS trip, or a caller could attach a suggestion to someone else's trip (IDOR guard)
  private TripStop requireStop(UUID itineraryId, UUID stopId) {
    TripStop stop = stopRepository.findById(stopId)
        .orElseThrow(() -> new InvalidRequestException("Stop not found in this trip: " + stopId));
    if (!stop.getItineraryDay().getItinerary().getId().equals(itineraryId)) {
      throw new InvalidRequestException("Stop not found in this trip: " + stopId);
    }
    return stop;
  }

  private ItineraryDay requireDay(UUID itineraryId, UUID dayId) {
    ItineraryDay day = dayRepository.findById(dayId)
        .orElseThrow(() -> new InvalidRequestException("Day not found in this trip: " + dayId));
    if (!day.getItinerary().getId().equals(itineraryId)) {
      throw new InvalidRequestException("Day not found in this trip: " + dayId);
    }
    return day;
  }

  private UUID parseUuid(String value, String name) {
    try {
      return UUID.fromString(value);
    } catch (RuntimeException e) {
      throw new InvalidRequestException(name + " must be a valid id");
    }
  }

  private LocalDate parseDate(String value) {
    try {
      return LocalDate.parse(value);
    } catch (RuntimeException e) {
      throw new InvalidRequestException("scheduledDate must be a date like 2026-05-01");
    }
  }

  // ==================== Base snapshot ====================

  /**
   * Records the values a suggestion is changing FROM, as they are right now. If any of them change later, the
   * suggestion is outdated. Fields the suggestion does not touch are not recorded, so changes to other fields of
   * the same stop do not outdate it.
   */
  private String snapshotBase(UUID itineraryId, SuggestionKind kind, UUID targetId, JsonNode content) {
    ObjectNode base = mapper.createObjectNode();
    switch (kind) {
      case STOP_CHANGE -> {
        TripStop stop = requireStop(itineraryId, targetId);
        base.put("dayId", stop.getItineraryDay().getId().toString());
        ObjectNode edit = mapper.createObjectNode();
        if (content.has("edit")) {
          for (String field : EDITABLE_STOP_FIELDS) {
            if (content.get("edit").has(field)) {
              putNullable(edit, field, SuggestionStaleness.currentValue(stop, field));
            }
          }
        }
        base.set("edit", edit);
      }
      case NEW_STOP, DAY_REMOVE -> {
        requireDay(itineraryId, targetId);
        base.put("exists", true);
      }
      case SWAP_DAYS -> {
        base.put("dayNumber", requireDay(itineraryId, targetId).getDayNumber());
        UUID other = parseUuid(content.path("otherDayId").asString(null), "otherDayId");
        base.put("otherDayNumber", requireDay(itineraryId, other).getDayNumber());
      }
      case NEW_DAY -> { }
    }
    return base.toString();
  }

  private void putNullable(ObjectNode node, String field, String value) {
    if (value == null) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }

  // ==================== Mapping ====================

  private SuggestionResponse toResponse(Suggestion suggestion, boolean mine) {
    SuggestionResponse response = new SuggestionResponse();
    response.setId(suggestion.getId());
    response.setItineraryId(suggestion.getItineraryId());
    response.setAuthorId(suggestion.getAuthorId());
    response.setMine(mine);
    response.setKind(suggestion.getKind());
    response.setTargetId(suggestion.getTargetId());
    response.setStatus(suggestion.getStatus());
    response.setCreatedAt(suggestion.getCreatedAt());
    response.setUpdatedAt(suggestion.getUpdatedAt());
    response.setSentAt(suggestion.getSentAt());
    response.setResolvedAt(suggestion.getResolvedAt());
    response.setResolvedBy(suggestion.getResolvedBy());
    if (mine) {
      response.setContent(mapper.readTree(suggestion.getContent()));
      if (suggestion.getSentContent() != null) {
        response.setSentContent(mapper.readTree(suggestion.getSentContent()));
      }
      response.setHasUnsentChanges(!suggestion.getContent().equals(suggestion.getSentContent()));
    } else {
      response.setContent(mapper.readTree(suggestion.getSentContent()));
    }
    return response;
  }
}
