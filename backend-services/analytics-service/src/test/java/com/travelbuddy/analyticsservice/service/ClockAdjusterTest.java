package com.travelbuddy.analyticsservice.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link ClockAdjuster} shifts skewed browser clocks without mutating server events.
 */
class ClockAdjusterTest {

  @Test
  void shiftsBrowserTimestampWhenSkewExceedsFiveSeconds() {
    Instant occurredAt = Instant.parse("2027-12-20T14:00:00Z");
    Instant sentAt = Instant.parse("2027-12-20T14:00:10Z");
    Instant receivedAt = Instant.parse("2026-12-20T14:00:10Z");

    Instant adjusted = ClockAdjuster.adjust("browser", occurredAt, sentAt, receivedAt);

    assertThat(adjusted).isEqualTo(Instant.parse("2026-12-20T14:00:00Z"));
  }

  @Test
  void leavesBrowserTimestampAloneWithinToleranceAndIgnoresServerEvents() {
    Instant occurredAt = Instant.parse("2026-12-20T14:00:00Z");
    Instant sentAt = Instant.parse("2026-12-20T14:00:02Z");
    Instant receivedAt = Instant.parse("2026-12-20T14:00:05Z");

    assertThat(ClockAdjuster.adjust("browser", occurredAt, sentAt, receivedAt)).isEqualTo(occurredAt);
    assertThat(ClockAdjuster.adjust("server", occurredAt, sentAt.plusSeconds(3600), receivedAt)).isEqualTo(occurredAt);
    assertThat(ClockAdjuster.adjust("browser", occurredAt, null, receivedAt)).isEqualTo(occurredAt);
  }
}
