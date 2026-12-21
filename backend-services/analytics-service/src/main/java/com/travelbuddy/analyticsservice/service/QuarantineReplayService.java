package com.travelbuddy.analyticsservice.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Replays un-replayed rows from {@code quarantine} after a schema or producer bug is fixed.
 */
@Service
public class QuarantineReplayService {

  private final JdbcTemplate jdbcTemplate;
  private final EventIngestionService ingestionService;
  private final ObjectMapper objectMapper;

  public QuarantineReplayService(
      JdbcTemplate jdbcTemplate,
      EventIngestionService ingestionService,
      ObjectMapper objectMapper) {
    this.jdbcTemplate = jdbcTemplate;
    this.ingestionService = ingestionService;
    this.objectMapper = objectMapper;
  }

  /**
   * Re-runs ingestion for every un-replayed quarantine row whose {@code reason} contains
   * {@code reasonFilter}. Marks {@code replayed_at} only when ingestion returns {@code ACCEPTED}
   * or {@code DUPLICATE}.
   */
  public ReplayReport replayByReason(String reasonFilter) {
    List<QuarantineRow> rows = jdbcTemplate.query(
        "SELECT id, topic, received_at, CAST(payload AS varchar) AS payload_text "
            + "FROM quarantine WHERE replayed_at IS NULL AND reason LIKE ? ORDER BY received_at ASC",
        (rs, rowNum) -> new QuarantineRow(
            rs.getObject("id", UUID.class),
            rs.getString("topic"),
            rs.getTimestamp("received_at").toInstant(),
            rs.getString("payload_text")),
        "%" + reasonFilter + "%");

    int accepted = 0;
    int duplicate = 0;
    int stillInvalid = 0;
    Instant now = Instant.now();

    for (QuarantineRow row : rows) {
      if (row.payloadText() == null || row.payloadText().isBlank()) {
        stillInvalid++;
        continue;
      }
      String rawJson = unwrapJsonString(row.payloadText());
      EventMetadata metadata = new EventMetadata(
          row.topic(), null, null, null, null, null, row.receivedAt());
      IngestionOutcome outcome = ingestionService.ingestJson(rawJson, metadata);
      switch (outcome) {
        case ACCEPTED -> {
          accepted++;
          markReplayed(row.id(), now);
        }
        case DUPLICATE -> {
          duplicate++;
          markReplayed(row.id(), now);
        }
        case QUARANTINED -> stillInvalid++;
      }
    }

    return new ReplayReport(rows.size(), accepted, duplicate, stillInvalid);
  }

  private String unwrapJsonString(String text) {
    try {
      JsonNode parsed = objectMapper.readTree(text);
      // H2 serializes CAST(jsonb AS varchar) as a quoted JSON string; unwrap once when needed.
      return parsed.isString() ? parsed.asString() : text;
    } catch (JacksonException ex) {
      return text;
    }
  }

  private void markReplayed(UUID id, Instant replayedAt) {
    jdbcTemplate.update(
        "UPDATE quarantine SET replayed_at = ? WHERE id = ?",
        Timestamp.from(replayedAt),
        id);
  }

  private record QuarantineRow(UUID id, String topic, Instant receivedAt, String payloadText) {
  }

  /** Summary returned by {@code POST /admin/quarantine/replay}. */
  public record ReplayReport(int attempted, int accepted, int duplicate, int stillInvalid) {
  }
}
