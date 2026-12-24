package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.QuarantineRow;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;

/**
 * Replays un-replayed rows from {@code quarantine} after a schema or producer bug is fixed.
 */
@Service
public class QuarantineReplayService {

  private final AnalyticsRepository repository;
  private final EventIngestionService ingestionService;
  private final ObjectMapper objectMapper;

  public QuarantineReplayService(
      AnalyticsRepository repository,
      EventIngestionService ingestionService,
      ObjectMapper objectMapper) {
    this.repository = repository;
    this.ingestionService = ingestionService;
    this.objectMapper = objectMapper;
  }

  /**
   * Re-runs ingestion for every un-replayed quarantine row whose {@code reason} contains
   * {@code reasonFilter}. Marks {@code replayed_at} only when ingestion returns {@code ACCEPTED}
   * or {@code DUPLICATE}.
   */
  public ReplayReport replayByReason(String reasonFilter) {
    List<QuarantineRow> rows = repository.findUnreplayedQuarantineByReason(reasonFilter);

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
          repository.markQuarantineReplayed(row.id(), now);
        }
        case DUPLICATE -> {
          duplicate++;
          repository.markQuarantineReplayed(row.id(), now);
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

  /** Summary returned by {@code POST /admin/quarantine/replay}. */
  public record ReplayReport(int attempted, int accepted, int duplicate, int stillInvalid) {
  }
}
