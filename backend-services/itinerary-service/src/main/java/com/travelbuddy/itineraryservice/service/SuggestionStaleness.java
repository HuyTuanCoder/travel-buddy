package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.Suggestion;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import com.travelbuddy.itineraryservice.model.TripStop;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.repository.SuggestionRepository;
import com.travelbuddy.itineraryservice.repository.TripStopRepository;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Decides whether a live suggestion is still valid by comparing the values it recorded when it was written
 * (its {@code base}) with the itinerary as it is now. It is evaluated when suggestions are listed and when one is
 * accepted, so it does not matter which code path changed the itinerary in between.
 * <p>
 * A suggestion is outdated when the stop or day it targets is gone, or when a value it changes was changed by
 * someone else. Changes to other fields of the same stop do not outdate it.
 */
@Component
public class SuggestionStaleness {

  private static final Set<SuggestionStatus> LIVE = EnumSet.of(SuggestionStatus.UNSENT, SuggestionStatus.PENDING);

  private final SuggestionRepository suggestionRepository;
  private final ItineraryDayRepository dayRepository;
  private final TripStopRepository stopRepository;
  private final ObjectMapper mapper;

  public SuggestionStaleness(SuggestionRepository suggestionRepository,
                             ItineraryDayRepository dayRepository,
                             TripStopRepository stopRepository,
                             ObjectMapper mapper) {
    this.suggestionRepository = suggestionRepository;
    this.dayRepository = dayRepository;
    this.stopRepository = stopRepository;
    this.mapper = mapper;
  }

  /** Marks every live suggestion of the trip that is no longer valid as OUTDATED and saves it. */
  public void refresh(UUID itineraryId) {
    for (Suggestion suggestion : suggestionRepository.findByItineraryIdOrderByCreatedAtAsc(itineraryId)) {
      if (LIVE.contains(suggestion.getStatus()) && isOutdated(suggestion)) {
        suggestion.setStatus(SuggestionStatus.OUTDATED);
        suggestionRepository.save(suggestion);
      }
    }
  }

  public boolean isOutdated(Suggestion suggestion) {
    JsonNode base = mapper.readTree(suggestion.getBase());
    // What the reviewer would apply: the sent version if there is one, else the author's own
    JsonNode content = mapper.readTree(
        suggestion.getSentContent() != null ? suggestion.getSentContent() : suggestion.getContent());
    return switch (suggestion.getKind()) {
      case STOP_CHANGE -> isStopChangeOutdated(suggestion.getTargetId(), base, content);
      case NEW_STOP, DAY_REMOVE -> dayRepository.findById(suggestion.getTargetId()).isEmpty();
      case SWAP_DAYS -> isSwapOutdated(suggestion, base, content);
      case NEW_DAY -> false;
    };
  }

  private boolean isStopChangeOutdated(UUID stopId, JsonNode base, JsonNode content) {
    Optional<TripStop> found = stopRepository.findById(stopId);
    if (found.isEmpty()) {
      return true;
    }
    TripStop stop = found.get();
    if (content.has("move")) {
      boolean movedElsewhere = !stop.getItineraryDay().getId().toString().equals(base.path("dayId").asString(null));
      UUID destination = UUID.fromString(content.get("move").path("dayId").asString(""));
      if (movedElsewhere || dayRepository.findById(destination).isEmpty()) {
        return true;
      }
    }
    JsonNode recorded = base.path("edit");
    for (String field : List.of("arrivalTime", "departureTime", "estimatedCost", "userNotes", "stopType")) {
      if (recorded.has(field) && !sameValue(recorded.get(field), currentValue(stop, field))) {
        return true;
      }
    }
    return false;
  }

  private boolean isSwapOutdated(Suggestion suggestion, JsonNode base, JsonNode content) {
    Optional<ItineraryDay> first = dayRepository.findById(suggestion.getTargetId());
    Optional<ItineraryDay> second = dayRepository.findById(UUID.fromString(content.path("otherDayId").asString("")));
    return first.isEmpty() || second.isEmpty()
        || first.get().getDayNumber() != base.path("dayNumber").asInt(-1)
        || second.get().getDayNumber() != base.path("otherDayNumber").asInt(-1);
  }

  private boolean sameValue(JsonNode recorded, String current) {
    return recorded.isNull() ? current == null : recorded.asString("").equals(current);
  }

  /** A stop's current value for one editable field, in the same text form a suggestion carries it. */
  static String currentValue(TripStop stop, String field) {
    return switch (field) {
      case "arrivalTime" -> stop.getArrivalTime() == null ? null : stop.getArrivalTime().toString();
      case "departureTime" -> stop.getDepartureTime() == null ? null : stop.getDepartureTime().toString();
      case "estimatedCost" -> stop.getEstimatedCost() == null ? null : stop.getEstimatedCost().toPlainString();
      case "userNotes" -> stop.getUserNotes();
      case "stopType" -> stop.getStopType() == null ? null : stop.getStopType().name();
      default -> null;
    };
  }
}
