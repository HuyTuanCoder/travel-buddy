package com.travelbuddy.analyticsservice.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link AnalyticsMetrics} registers bounded counters and freshness gauges, normalizes
 * null/blank tags to {@code "unknown"}, and tracks only accepted non-null timestamps monotonically.
 */
class AnalyticsMetricsTest {

  @Test
  void freshnessGaugeStartsAtMinusOneAndUpdatesOnlyForAcceptedNonNullTimestamps() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AnalyticsMetrics metrics = new AnalyticsMetrics(registry);

    assertThat(registry.get("analytics_source_freshness_seconds").tag("source", "server").gauge().value())
        .isEqualTo(-1.0);
    assertThat(registry.get("analytics_source_freshness_seconds").tag("source", "browser").gauge().value())
        .isEqualTo(-1.0);

    // Non-accepted or null timestamp must not change freshness.
    metrics.recordIngested("DUPLICATE", "server", Instant.now().minusSeconds(5));
    metrics.recordIngested("ACCEPTED", "server", null);
    assertThat(registry.get("analytics_source_freshness_seconds").tag("source", "server").gauge().value())
        .isEqualTo(-1.0);

    Instant recent = Instant.now().minusSeconds(10);
    Instant older = recent.minusSeconds(300);
    metrics.recordIngested("ACCEPTED", "server", recent);
    metrics.recordIngested("ACCEPTED", "server", older);

    double freshness = registry.get("analytics_source_freshness_seconds").tag("source", "server").gauge().value();
    // Because the older event cannot overwrite the newer timestamp, freshness stays near 10s, not 310s.
    assertThat(freshness).isBetween(0.0, 60.0);
  }

  @Test
  void recordsQuarantineIngestErrorsSequenceGapsAndSanitizesBlankTags() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AnalyticsMetrics metrics = new AnalyticsMetrics(registry);

    metrics.recordIngested(null, "   ", null);
    metrics.recordQuarantined("");
    metrics.recordQuarantined("SCHEMA_INVALID");
    metrics.recordIngestError(null);
    metrics.recordIngestError("DB_TIMEOUT");
    metrics.recordSequenceGap();
    metrics.recordSequenceGap();

    assertThat(registry.get("analytics_events_ingested_total")
        .tag("outcome", "unknown").tag("source", "unknown").counter().count()).isEqualTo(1.0);
    assertThat(registry.get("analytics_quarantine_total")
        .tag("reason", "unknown").counter().count()).isEqualTo(1.0);
    assertThat(registry.get("analytics_quarantine_total")
        .tag("reason", "SCHEMA_INVALID").counter().count()).isEqualTo(1.0);
    assertThat(registry.get("analytics_ingest_errors_total")
        .tag("reason", "unknown").counter().count()).isEqualTo(1.0);
    assertThat(registry.get("analytics_ingest_errors_total")
        .tag("reason", "DB_TIMEOUT").counter().count()).isEqualTo(1.0);
    assertThat(registry.get("analytics_sequence_gap_total").counter().count()).isEqualTo(2.0);
  }
}
