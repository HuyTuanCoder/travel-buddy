package com.travelbuddy.itineraryservice.model;

/**
 * Where a suggestion is in its life. UNSENT is private to the author; everything else is visible to all members.
 * <pre>
 * UNSENT --send--> PENDING --accept--> ACCEPTED
 *                     |  \--reject--> REJECTED
 *                     |  \--target changed--> OUTDATED   (UNSENT can also become OUTDATED)
 *                     \--withdraw--> UNSENT
 * </pre>
 */
public enum SuggestionStatus {
  UNSENT,
  PENDING,
  ACCEPTED,
  REJECTED,
  OUTDATED
}
