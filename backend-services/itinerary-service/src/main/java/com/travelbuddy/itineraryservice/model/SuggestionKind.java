package com.travelbuddy.itineraryservice.model;

/**
 * What a suggestion is about. A person has at most one live suggestion per existing target
 * (stop or day), so every change to the same stop is folded into one {@link #STOP_CHANGE}.
 * The shape of the suggestion's JSON content depends on the kind:
 * <ul>
 *   <li>{@link #STOP_CHANGE}: target is a stop. Content may carry {@code edit} (arrivalTime, departureTime,
 *       estimatedCost, userNotes, stopType), {@code move} ({dayId, position}), or {@code remove: true}
 *       optionally with {@code replaceWith} (a new stop that takes its place).</li>
 *   <li>{@link #NEW_STOP}: target is the day the stop is added to. Content is the new stop
 *       (googlePlaceId, stopType required; times, cost, notes optional).</li>
 *   <li>{@link #DAY_REMOVE}: target is the day to remove. Content is {@code {"remove": true}}.</li>
 *   <li>{@link #NEW_DAY}: no target. Content may carry scheduledDate and the day's {@code stops}.</li>
 *   <li>{@link #SWAP_DAYS}: target is one day; content carries {@code otherDayId}.</li>
 * </ul>
 */
public enum SuggestionKind {
  STOP_CHANGE,
  NEW_STOP,
  DAY_REMOVE,
  NEW_DAY,
  SWAP_DAYS
}
