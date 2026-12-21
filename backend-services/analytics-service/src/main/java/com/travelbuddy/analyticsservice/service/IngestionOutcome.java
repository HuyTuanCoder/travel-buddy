package com.travelbuddy.analyticsservice.service;

/**
 * Terminal outcome of ingesting one analytics event.
 */
public enum IngestionOutcome {
  /** Stored in {@code raw_*_events} and projected into clean fact tables. */
  ACCEPTED,
  /** Already existed under {@code (event_id, occurred_at)}; facts left untouched. */
  DUPLICATE,
  /** Failed schema validation or JSON decoding and recorded in {@code quarantine}. */
  QUARANTINED
}
