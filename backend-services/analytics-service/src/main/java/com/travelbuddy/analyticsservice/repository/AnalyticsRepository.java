package com.travelbuddy.analyticsservice.repository;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for raw analytics hypertables, {@code actor_map}, {@code quarantine},
 * {@code trip_lifecycle}, and {@code user_day_activity}.
 *
 * <p>Uses PostgreSQL/TimescaleDB {@code INSERT ... ON CONFLICT DO NOTHING} in production so
 * concurrent duplicate deliveries never abort the surrounding transaction or double-count facts.
 * H2 (PostgreSQL compatibility mode) does not parse {@code ON CONFLICT}, so unit/integration tests
 * running on H2 fall back to catching {@link DuplicateKeyException} on the same unique constraints.
 */
@Repository
public class AnalyticsRepository {

  private final JdbcTemplate jdbcTemplate;
  private final boolean supportsOnConflict;

  public AnalyticsRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
    this.supportsOnConflict = detectPostgresOnConflict(jdbcTemplate.getDataSource());
  }

  /**
   * Returns the existing pseudonymous {@code actor_ref} for {@code userId}, or atomically creates
   * a new mapping in {@code actor_map}.
   *
   * <p>The {@code INSERT ... ON CONFLICT (user_id) DO NOTHING} followed by {@code SELECT} avoids
   * duplicate-key failures when two consumer threads process a new user's first events concurrently.
   */
  public UUID findOrCreateActorRef(UUID userId) {
    UUID candidate = UUID.randomUUID();
    if (supportsOnConflict) {
      jdbcTemplate.update(
          "INSERT INTO actor_map (actor_ref, user_id) VALUES (?, ?) ON CONFLICT (user_id) DO NOTHING",
          candidate,
          userId);
    } else {
      try {
        jdbcTemplate.update(
            "INSERT INTO actor_map (actor_ref, user_id) VALUES (?, ?)",
            candidate,
            userId);
      } catch (DuplicateKeyException ignored) {
        // Concurrent or repeat lookup on H2: read the winning row below.
      }
    }
    return jdbcTemplate.queryForObject(
        "SELECT actor_ref FROM actor_map WHERE user_id = ?",
        UUID.class,
        userId);
  }

  /**
   * Inserts an accepted event into {@code raw_server_events} or {@code raw_browser_events}.
   *
   * @return {@code 1} when newly inserted, or {@code 0} when the {@code (event_id, occurred_at)}
   *         dedupe key already existed (caller must skip fact projection when {@code 0})
   */
  public int insertRawEventIfAbsent(
      String source,
      UUID eventId,
      Instant occurredAt,
      Instant occurredAtAdjusted,
      Instant receivedAt,
      String eventType,
      int schemaVersion,
      UUID actorRef,
      UUID tripId,
      Long seq,
      String correlationId,
      String producer,
      UUID sessionId,
      String appVersion,
      String projectedJson) {
    String table = AnalyticsConstants.SOURCE_BROWSER.equals(source) ? "raw_browser_events" : "raw_server_events";
    String baseSql = "INSERT INTO " + table + " ("
        + "event_id, occurred_at, occurred_at_adjusted, received_at, event_type, schema_version, "
        + "actor_ref, trip_id, seq, correlation_id, producer, session_id, app_version, data"
        + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))";
    Object[] args = {
        eventId,
        Timestamp.from(occurredAt),
        Timestamp.from(occurredAtAdjusted),
        Timestamp.from(receivedAt),
        eventType,
        schemaVersion,
        actorRef,
        tripId,
        seq,
        correlationId,
        producer,
        sessionId,
        appVersion,
        projectedJson
    };
    if (supportsOnConflict) {
      return jdbcTemplate.update(baseSql + " ON CONFLICT (event_id, occurred_at) DO NOTHING", args);
    }
    try {
      return jdbcTemplate.update(baseSql, args);
    } catch (DuplicateKeyException ignored) {
      return 0;
    }
  }

  /** Records a schema-rejected or undecodable event in {@code quarantine}. */
  public void insertQuarantine(
      String topic,
      String eventType,
      String reason,
      String safePayloadJson,
      Instant receivedAt) {
    jdbcTemplate.update(
        "INSERT INTO quarantine (id, received_at, topic, event_type, reason, payload) "
            + "VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))",
        UUID.randomUUID(),
        Timestamp.from(receivedAt),
        topic,
        eventType,
        reason,
        safePayloadJson);
  }

  /** Ensures a {@code trip_lifecycle} row exists for {@code tripId} before applying updates. */
  public void ensureTripLifecycle(UUID tripId) {
    if (supportsOnConflict) {
      jdbcTemplate.update(
          "INSERT INTO trip_lifecycle (trip_id) VALUES (?) ON CONFLICT (trip_id) DO NOTHING",
          tripId);
      return;
    }
    try {
      jdbcTemplate.update("INSERT INTO trip_lifecycle (trip_id) VALUES (?)", tripId);
    } catch (DuplicateKeyException ignored) {
      // Row already exists.
    }
  }

  /** Returns the current {@code trip_lifecycle} row for {@code tripId}, if present. */
  public Optional<TripLifecycleRow> findTripLifecycle(UUID tripId) {
    var rows = jdbcTemplate.query(
        "SELECT trip_id, last_seq, created_at, dated_at, first_stop_at, first_invite_at, "
            + "second_member_at, started_at, completed_at, deleted_at, stop_count, ai_stop_count, "
            + "member_count, collaboration_mode, destination_country "
            + "FROM trip_lifecycle WHERE trip_id = ?",
        (rs, rowNum) -> new TripLifecycleRow(
            rs.getObject("trip_id", UUID.class),
            rs.getLong("last_seq"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("dated_at")),
            toInstant(rs.getTimestamp("first_stop_at")),
            toInstant(rs.getTimestamp("first_invite_at")),
            toInstant(rs.getTimestamp("second_member_at")),
            toInstant(rs.getTimestamp("started_at")),
            toInstant(rs.getTimestamp("completed_at")),
            toInstant(rs.getTimestamp("deleted_at")),
            rs.getInt("stop_count"),
            rs.getInt("ai_stop_count"),
            rs.getInt("member_count"),
            rs.getString("collaboration_mode"),
            rs.getString("destination_country")),
        tripId);
    return rows.stream().findFirst();
  }

  /** Updates a {@code trip_lifecycle} row inside the caller's ingestion transaction. */
  public void updateTripLifecycle(TripLifecycleRow row, Instant updatedAt) {
    jdbcTemplate.update(
        "UPDATE trip_lifecycle SET "
            + "last_seq = ?, created_at = ?, dated_at = ?, first_stop_at = ?, first_invite_at = ?, "
            + "second_member_at = ?, started_at = ?, completed_at = ?, deleted_at = ?, "
            + "stop_count = ?, ai_stop_count = ?, member_count = ?, collaboration_mode = ?, "
            + "destination_country = ?, updated_at = ? "
            + "WHERE trip_id = ?",
        row.lastSeq(),
        toTimestamp(row.createdAt()),
        toTimestamp(row.datedAt()),
        toTimestamp(row.firstStopAt()),
        toTimestamp(row.firstInviteAt()),
        toTimestamp(row.secondMemberAt()),
        toTimestamp(row.startedAt()),
        toTimestamp(row.completedAt()),
        toTimestamp(row.deletedAt()),
        row.stopCount(),
        row.aiStopCount(),
        row.memberCount(),
        row.collaborationMode(),
        row.destinationCountry(),
        Timestamp.from(updatedAt),
        row.tripId());
  }

  /** Increments daily activity counters for a pseudonymous actor on {@code day} (UTC). */
  public void recordUserDayActivity(UUID actorRef, LocalDate day, Instant occurredAt, boolean countSession) {
    int sessionDelta = countSession ? 1 : 0;
    int updated = jdbcTemplate.update(
        "UPDATE user_day_activity SET event_count = event_count + 1, "
            + "session_count = session_count + ?, "
            + "first_event_at = CASE WHEN ? < first_event_at THEN ? ELSE first_event_at END "
            + "WHERE actor_ref = ? AND activity_day = ?",
        sessionDelta,
        Timestamp.from(occurredAt),
        Timestamp.from(occurredAt),
        actorRef,
        day);
    if (updated == 0) {
      if (supportsOnConflict) {
        jdbcTemplate.update(
            "INSERT INTO user_day_activity (actor_ref, activity_day, event_count, session_count, first_event_at) "
                + "VALUES (?, ?, 1, ?, ?) ON CONFLICT (actor_ref, activity_day) DO NOTHING",
            actorRef,
            day,
            sessionDelta,
            Timestamp.from(occurredAt));
      } else {
        try {
          jdbcTemplate.update(
              "INSERT INTO user_day_activity (actor_ref, activity_day, event_count, session_count, first_event_at) "
                  + "VALUES (?, ?, 1, ?, ?)",
              actorRef,
              day,
              sessionDelta,
              Timestamp.from(occurredAt));
        } catch (DuplicateKeyException ignored) {
          // Concurrent insert won on H2.
        }
      }
    }
  }

  /** Clears derived fact tables prior to a full Kappa rebuild from raw events. */
  public void clearDerivedFacts() {
    jdbcTemplate.update("DELETE FROM trip_lifecycle");
    jdbcTemplate.update("DELETE FROM user_day_activity");
  }

  /**
   * Loads one page of raw server and browser events ordered by {@code (occurred_at, event_id)}.
   * Keyset pagination avoids duplicates and skips when multiple events share {@code occurred_at}.
   */
  public List<RawReplayRow> findRawEventsPage(Instant afterOccurredAt, UUID afterEventId, int limit) {
    String sql;
    Object[] args;
    if (afterOccurredAt == null || afterEventId == null) {
      sql = """
          SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, CAST(data AS varchar) AS data_text
          FROM (
            SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, data
            FROM raw_server_events
            UNION ALL
            SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, data
            FROM raw_browser_events
          ) all_events
          ORDER BY occurred_at ASC, event_id ASC
          LIMIT ?
          """;
      args = new Object[] {limit};
    } else {
      Timestamp cursorTs = Timestamp.from(afterOccurredAt);
      sql = """
          SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, CAST(data AS varchar) AS data_text
          FROM (
            SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, data
            FROM raw_server_events
            UNION ALL
            SELECT event_id, event_type, trip_id, actor_ref, seq, occurred_at, occurred_at_adjusted, session_id, data
            FROM raw_browser_events
          ) all_events
          WHERE occurred_at > ? OR (occurred_at = ? AND event_id > ?)
          ORDER BY occurred_at ASC, event_id ASC
          LIMIT ?
          """;
      args = new Object[] {cursorTs, cursorTs, afterEventId, limit};
    }
    return jdbcTemplate.query(sql, (rs, rowNum) -> new RawReplayRow(
        rs.getObject("event_id", UUID.class),
        rs.getString("event_type"),
        rs.getObject("trip_id", UUID.class),
        rs.getObject("actor_ref", UUID.class),
        rs.getObject("seq") == null ? null : rs.getLong("seq"),
        rs.getTimestamp("occurred_at").toInstant(),
        rs.getTimestamp("occurred_at_adjusted").toInstant(),
        rs.getObject("session_id", UUID.class),
        rs.getString("data_text")), args);
  }

  /** Returns total raw event counts grouped by {@code event_type} across server and browser tables. */
  public Map<String, Long> eventCountsByType() {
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

  /** Fetches un-replayed quarantine rows whose {@code reason} contains {@code reasonFilter}. */
  public List<QuarantineRow> findUnreplayedQuarantineByReason(String reasonFilter) {
    return jdbcTemplate.query(
        "SELECT id, topic, received_at, CAST(payload AS varchar) AS payload_text "
            + "FROM quarantine WHERE replayed_at IS NULL AND reason LIKE ? ORDER BY received_at ASC",
        (rs, rowNum) -> new QuarantineRow(
            rs.getObject("id", UUID.class),
            rs.getString("topic"),
            rs.getTimestamp("received_at").toInstant(),
            rs.getString("payload_text")),
        "%" + reasonFilter + "%");
  }

  /** Marks a quarantine row as successfully replayed. */
  public void markQuarantineReplayed(UUID id, Instant replayedAt) {
    jdbcTemplate.update(
        "UPDATE quarantine SET replayed_at = ? WHERE id = ?",
        Timestamp.from(replayedAt),
        id);
  }

  private static boolean detectPostgresOnConflict(DataSource dataSource) {
    if (dataSource == null) {
      return true;
    }
    Connection conn = DataSourceUtils.getConnection(dataSource);
    try {
      String product = conn.getMetaData().getDatabaseProductName();
      return product == null || !product.toLowerCase().contains("h2");
    } catch (SQLException ex) {
      throw new IllegalStateException("Failed to detect database product name", ex);
    } finally {
      DataSourceUtils.releaseConnection(conn, dataSource);
    }
  }

  private static Instant toInstant(Timestamp ts) {
    return ts == null ? null : ts.toInstant();
  }

  private static Timestamp toTimestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }

  /** Immutable snapshot of a row in {@code trip_lifecycle}. */
  public record TripLifecycleRow(
      UUID tripId,
      long lastSeq,
      Instant createdAt,
      Instant datedAt,
      Instant firstStopAt,
      Instant firstInviteAt,
      Instant secondMemberAt,
      Instant startedAt,
      Instant completedAt,
      Instant deletedAt,
      int stopCount,
      int aiStopCount,
      int memberCount,
      String collaborationMode,
      String destinationCountry) {
  }

  /** Immutable snapshot of a raw event loaded during paged Kappa rebuilds. */
  public record RawReplayRow(
      UUID eventId,
      String eventType,
      UUID tripId,
      UUID actorRef,
      Long seq,
      Instant occurredAt,
      Instant occurredAtAdjusted,
      UUID sessionId,
      String dataJson) {
  }

  /** Immutable snapshot of an un-replayed row in {@code quarantine}. */
  public record QuarantineRow(
      UUID id,
      String topic,
      Instant receivedAt,
      String payloadText) {
  }
}
