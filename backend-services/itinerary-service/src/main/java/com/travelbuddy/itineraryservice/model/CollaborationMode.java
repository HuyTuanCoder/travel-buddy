package com.travelbuddy.itineraryservice.model;

/**
 * Per-trip setting, changed only by the owner, that decides whether editors may change the trip directly.
 * <ul>
 *   <li>{@link #OPEN}: editors change the itinerary directly (the behavior before this setting existed).</li>
 *   <li>{@link #REVIEW}: only the owner changes the itinerary; editors can only make suggestions.</li>
 * </ul>
 */
public enum CollaborationMode {
  OPEN,
  REVIEW
}
