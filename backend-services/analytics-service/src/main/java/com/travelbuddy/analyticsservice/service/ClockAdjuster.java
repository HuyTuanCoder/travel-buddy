package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;

import java.time.Duration;
import java.time.Instant;

/**
 * Computes {@code occurred_at_adjusted} without ever mutating {@code occurred_at}.
 *
 * <p>Keeping {@code occurred_at} untouched preserves the exact dedupe key
 * {@code (event_id, occurred_at)} across retries. Only browser events whose client clock skew
 * ({@code |receivedAt - sentAt|}) exceeds five seconds are shifted for reporting.
 */
public final class ClockAdjuster {

  static final Duration MAX_UNADJUSTED_SKEW = Duration.ofSeconds(5);

  private ClockAdjuster() {
  }

  /**
   * Returns the reporting timestamp adjusted for browser clock skew when needed.
   *
   * @param source     {@code "server"} or {@code "browser"}
   * @param occurredAt event timestamp emitted by the source (never mutated)
   * @param sentAt     browser send timestamp, or {@code null} when absent
   * @param receivedAt server arrival timestamp, or {@code null} when absent
   * @return adjusted reporting timestamp
   */
  public static Instant adjust(String source, Instant occurredAt, Instant sentAt, Instant receivedAt) {
    if (!AnalyticsConstants.SOURCE_BROWSER.equals(source) || sentAt == null || receivedAt == null) {
      return occurredAt;
    }
    Duration skew = Duration.between(sentAt, receivedAt);
    if (skew.abs().compareTo(MAX_UNADJUSTED_SKEW) <= 0) {
      return occurredAt;
    }
    return occurredAt.plus(skew);
  }
}
