package com.travelbuddy.analyticsservice.metrics;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pipeline data-observability metrics exposed via Micrometer / Prometheus.
 *
 * <p>Tracks ingestion outcomes, quarantine reasons, sequence gaps, ingest errors, and source
 * freshness (seconds since the newest {@code occurred_at} observed per source; {@code -1} until
 * the first event arrives). Uses bounded tag values only (never {@code userId} or {@code tripId})
 * to prevent unbounded Prometheus cardinality.
 */
@Component
public class AnalyticsMetrics {

  private final MeterRegistry registry;
  private final ConcurrentHashMap<String, AtomicLong> lastEventEpochSeconds = new ConcurrentHashMap<>();
  private final Counter sequenceGaps;

  public AnalyticsMetrics(MeterRegistry registry) {
    this.registry = registry;
    this.sequenceGaps = Counter.builder("analytics_sequence_gap_total")
        .description("Cumulative count of per-trip sequence gaps observed during projection")
        .register(registry);
    registerFreshnessGauge(AnalyticsConstants.SOURCE_SERVER);
    registerFreshnessGauge(AnalyticsConstants.SOURCE_BROWSER);
  }

  public void recordIngested(String outcome, String source, Instant occurredAt) {
    Counter.builder("analytics_events_ingested_total")
        .tag("outcome", safeTag(outcome))
        .tag("source", safeTag(source))
        .register(registry)
        .increment();
    if ("ACCEPTED".equals(outcome) && occurredAt != null) {
      AtomicLong slot = lastEventEpochSeconds.computeIfAbsent(safeTag(source), ignored -> new AtomicLong(-1L));
      long epoch = occurredAt.getEpochSecond();
      // Keep the newest observed occurred_at atomically across concurrent consumer threads.
      slot.accumulateAndGet(epoch, Math::max);
    }
  }

  public void recordQuarantined(String reason) {
    Counter.builder("analytics_quarantine_total")
        .tag("reason", safeTag(reason))
        .register(registry)
        .increment();
  }

  public void recordIngestError(String reason) {
    Counter.builder("analytics_ingest_errors_total")
        .tag("reason", safeTag(reason))
        .register(registry)
        .increment();
  }

  public void recordSequenceGap() {
    sequenceGaps.increment();
  }

  private void registerFreshnessGauge(String source) {
    AtomicLong slot = lastEventEpochSeconds.computeIfAbsent(source, ignored -> new AtomicLong(-1L));
    Gauge.builder("analytics_source_freshness_seconds", slot, value -> {
          long last = value.get();
          if (last < 0) {
            return -1.0;
          }
          return Math.max(0.0, (double) Duration.between(Instant.ofEpochSecond(last), Instant.now()).toSeconds());
        })
        .tag("source", source)
        .description("Seconds elapsed since the newest accepted occurred_at for this source (-1 if empty)")
        .register(registry);
  }

  private static String safeTag(String raw) {
    return (raw == null || raw.isBlank()) ? "unknown" : raw;
  }
}
