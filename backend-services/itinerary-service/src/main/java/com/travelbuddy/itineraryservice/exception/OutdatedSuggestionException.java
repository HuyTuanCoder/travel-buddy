package com.travelbuddy.itineraryservice.exception;

/**
 * Thrown when a reviewer accepts a suggestion whose target changed since it was written. Unlike other errors it
 * must NOT roll the transaction back, because the suggestion's new OUTDATED status has to be saved.
 */
public class OutdatedSuggestionException extends ConflictException {
  public OutdatedSuggestionException(String message) {
    super(message);
  }
}
