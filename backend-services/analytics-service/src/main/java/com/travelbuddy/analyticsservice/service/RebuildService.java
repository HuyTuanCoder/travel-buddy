package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.config.AnalyticsProperties;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.RawReplayRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rebuilds derived fact tables ({@code trip_lifecycle}, {@code user_day_activity}) from the
 * immutable raw event tables using keyset pagination and compares event counts before and after
 * (Kappa rebuild).
 */
@Service
public class RebuildService {

  private final AnalyticsRepository repository;
  private final FactProjector factProjector;
  private final ObjectMapper objectMapper;
  private final int pageSize;

  public RebuildService(
      AnalyticsRepository repository,
      FactProjector factProjector,
      ObjectMapper objectMapper,
      AnalyticsProperties properties) {
    this.repository = repository;
    this.factProjector = factProjector;
    this.objectMapper = objectMapper;
    this.pageSize = Math.max(1, properties.getRebuildPageSize());
  }

  /**
   * Clears derived facts, replays every raw event in {@code (occurred_at, event_id)} order in
   * bounded pages, and returns the before/after raw event count reconciliation summary.
   */
  @Transactional
  public RebuildReport rebuildFacts() {
    Map<String, Long> beforeCounts = repository.eventCountsByType();
    repository.clearDerivedFacts();

    int totalReplayed = 0;
    Instant cursorOccurredAt = null;
    UUID cursorEventId = null;

    while (true) {
      List<RawReplayRow> page = repository.findRawEventsPage(cursorOccurredAt, cursorEventId, pageSize);
      if (page.isEmpty()) {
        break;
      }
      for (RawReplayRow row : page) {
        JsonNode data = objectMapper.readTree(row.dataJson());
        // H2 serializes CAST(jsonb AS varchar) as a quoted JSON string; unwrap once when needed.
        if (data.isString()) {
          data = objectMapper.readTree(data.asString());
        }
        factProjector.apply(
            row.eventType(),
            row.tripId(),
            row.actorRef(),
            row.seq(),
            row.occurredAtAdjusted(),
            row.sessionId() != null,
            data);
        totalReplayed++;
      }
      RawReplayRow last = page.get(page.size() - 1);
      cursorOccurredAt = last.occurredAt();
      cursorEventId = last.eventId();
      if (page.size() < pageSize) {
        break;
      }
    }

    Map<String, Long> afterCounts = repository.eventCountsByType();
    return new RebuildReport(totalReplayed, beforeCounts.equals(afterCounts), beforeCounts, afterCounts);
  }

  /** Summary returned by {@code POST /admin/rebuild}. */
  public record RebuildReport(
      int eventsReplayed,
      boolean countsMatch,
      Map<String, Long> beforeCounts,
      Map<String, Long> afterCounts) {
  }
}
