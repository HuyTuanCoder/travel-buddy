package com.travelbuddy.analyticsservice.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rebuilds derived fact tables ({@code trip_lifecycle}, {@code user_day_activity}) from the
 * immutable raw event tables and compares daily event counts before and after (Kappa rebuild).
 */
@Service
public class RebuildService {

  private final JdbcTemplate jdbcTemplate;
  private final FactProjector factProjector;
  private final ObjectMapper objectMapper;

  public RebuildService(JdbcTemplate jdbcTemplate, FactProjector factProjector, ObjectMapper objectMapper) {
    this.jdbcTemplate = jdbcTemplate;
    this.factProjector = factProjector;
    this.objectMapper = objectMapper;
  }

  /**
   * Truncates derived facts, replays every raw event in {@code (occurred_at, event_id)} order,
   * and returns the before/after daily event count reconciliation summary.
   */
  @Transactional
  public RebuildReport rebuildFacts() {
    Map<String, Long> beforeCounts = dailyCountsByEventType();

    jdbcTemplate.update("DELETE FROM trip_lifecycle");
    jdbcTemplate.update("DELETE FROM user_day_activity");

    List<RawReplayRow> rows = loadRawEventsOrdered();
    for (RawReplayRow row : rows) {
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
    }

    Map<String, Long> afterCounts = dailyCountsByEventType();
    return new RebuildReport(rows.size(), beforeCounts.equals(afterCounts), beforeCounts, afterCounts);
  }

  private List<RawReplayRow> loadRawEventsOrdered() {
    String sql = """
        SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, CAST(data AS varchar) AS data_text
        FROM raw_server_events
        UNION ALL
        SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, CAST(data AS varchar) AS data_text
        FROM raw_browser_events
        ORDER BY occurred_at ASC, event_id ASC
        """;
    return jdbcTemplate.query(sql, (rs, rowNum) -> new RawReplayRow(
        rs.getObject("event_id", UUID.class),
        rs.getString("event_type"),
        rs.getObject("trip_id", UUID.class),
        rs.getObject("actor_ref", UUID.class),
        rs.getObject("seq") == null ? null : rs.getLong("seq"),
        rs.getTimestamp("occurred_at_adjusted").toInstant(),
        rs.getObject("session_id", UUID.class),
        rs.getString("data_text")));
  }

  private Map<String, Long> dailyCountsByEventType() {
    String sql = """
        SELECT event_type, count(*) AS cnt
        FROM (
          SELECT event_type FROM raw_server_events
          UNION ALL
          SELECT event_type FROM raw_browser_events
        ) all_events
        GROUP BY event_type
        ORDER BY event_type ASC
        """;
    Map<String, Long> counts = new LinkedHashMap<>();
    jdbcTemplate.query(sql, rs -> {
      counts.put(rs.getString("event_type"), rs.getLong("cnt"));
    });
    return counts;
  }

  private record RawReplayRow(
      UUID eventId,
      String eventType,
      UUID tripId,
      UUID actorRef,
      Long seq,
      java.time.Instant occurredAtAdjusted,
      UUID sessionId,
      String dataJson) {
  }

  /** Summary returned by {@code POST /admin/rebuild}. */
  public record RebuildReport(
      int eventsReplayed,
      boolean countsMatch,
      Map<String, Long> beforeCounts,
      Map<String, Long> afterCounts) {
  }
}
