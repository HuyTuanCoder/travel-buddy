package com.travelbuddy.analyticsservice.ingest;

import java.util.List;

/**
 * Response body returned with {@code 202 Accepted} after valid browser events are broker-confirmed.
 *
 * @param accepted count of events confirmed by Kafka ({@code ui.events})
 * @param rejected per-event envelope failures that were not published
 */
public record ActivityBatchResponse(
    int accepted,
    List<RejectedEvent> rejected) {

  /** Describes one rejected event inside a batch. */
  public record RejectedEvent(String eventId, String reason) {
  }
}
