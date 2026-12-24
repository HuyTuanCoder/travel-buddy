package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.consumer.JsonFieldReaders;
import com.travelbuddy.analyticsservice.consumer.SchemaValidator;
import com.travelbuddy.analyticsservice.consumer.ValidationResult;
import com.travelbuddy.analyticsservice.metrics.AnalyticsMetrics;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Core transactional ingestion pipeline shared by future Kafka consumers and replay tooling.
 *
 * <p>Guarantees at-least-once delivery yields exactly-once counting effects: raw insertion uses
 * {@code ON CONFLICT (event_id, occurred_at) DO NOTHING}, and {@link FactProjector} runs strictly
 * when the insert returned {@code 1} inside the same database transaction.
 */
@Service
public class EventIngestionService {

  private static final Logger log = LoggerFactory.getLogger(EventIngestionService.class);

  private final ObjectMapper objectMapper;
  private final SchemaValidator schemaValidator;
  private final ActorRefService actorRefService;
  private final AnalyticsRepository repository;
  private final FactProjector factProjector;
  private final AnalyticsMetrics metrics;

  public EventIngestionService(
      ObjectMapper objectMapper,
      SchemaValidator schemaValidator,
      ActorRefService actorRefService,
      AnalyticsRepository repository,
      FactProjector factProjector,
      AnalyticsMetrics metrics) {
    this.objectMapper = objectMapper;
    this.schemaValidator = schemaValidator;
    this.actorRefService = actorRefService;
    this.repository = repository;
    this.factProjector = factProjector;
    this.metrics = metrics;
  }

  /**
   * Decodes raw JSON bytes and delegates to {@link #ingest(JsonNode, EventMetadata)}.
   * Undecodable payloads are quarantined immediately so malformed bytes never stall a partition.
   */
  @Transactional
  public IngestionOutcome ingestJson(String rawJson, EventMetadata metadata) {
    long startNanos = System.nanoTime();
    Instant receivedAt = metadata.receivedAt() != null ? metadata.receivedAt() : Instant.now();
    JsonNode envelope;
    try {
      envelope = objectMapper.readTree(rawJson);
    } catch (JacksonException ex) {
      repository.insertQuarantine(metadata.topic(), null, "invalid JSON: " + ex.getOriginalMessage(), null, receivedAt);
      metrics.recordQuarantined("invalid_json");
      metrics.recordIngested(IngestionOutcome.QUARANTINED.name(), "unknown", null);
      logOutcome(null, null, metadata, IngestionOutcome.QUARANTINED, startNanos);
      return IngestionOutcome.QUARANTINED;
    }
    return ingest(envelope, metadata);
  }

  /**
   * Validates, pseudonymises, persists, and projects a parsed event envelope inside one DB transaction.
   *
   * @param envelope parsed event envelope JSON
   * @param metadata transport metadata (topic, partition, offset, key, correlationId, traceparent)
   * @return {@link IngestionOutcome#ACCEPTED}, {@link IngestionOutcome#DUPLICATE}, or
   *         {@link IngestionOutcome#QUARANTINED}
   */
  @Transactional
  public IngestionOutcome ingest(JsonNode envelope, EventMetadata metadata) {
    long startNanos = System.nanoTime();
    Instant receivedAt = metadata.receivedAt() != null ? metadata.receivedAt() : Instant.now();
    String eventType = JsonFieldReaders.textOrNull(envelope, "eventType");
    String eventIdText = JsonFieldReaders.textOrNull(envelope, "eventId");
    String correlationId = metadata.correlationId() != null
        ? metadata.correlationId()
        : JsonFieldReaders.textOrNull(envelope, AnalyticsConstants.CORRELATION_ID_KEY);

    // Save any caller-scoped MDC value so nested calls never erase an outer HTTP request's ID.
    String previousCorrelationId = MDC.get(AnalyticsConstants.CORRELATION_ID_KEY);
    if (correlationId != null) {
      MDC.put(AnalyticsConstants.CORRELATION_ID_KEY, correlationId);
    }
    try {
      ValidationResult validation = schemaValidator.validate(envelope, true);
      if (!validation.valid()) {
        String safePayload = validation.projectedData() == null
            ? null
            : objectMapper.writeValueAsString(validation.projectedData());
        repository.insertQuarantine(
            metadata.topic(),
            eventType,
            String.join("; ", validation.errors()),
            safePayload,
            receivedAt);
        metrics.recordQuarantined("schema_invalid");
        metrics.recordIngested(
            IngestionOutcome.QUARANTINED.name(),
            JsonFieldReaders.textOrNull(envelope, "source"),
            null);
        logOutcome(eventIdText, eventType, metadata, IngestionOutcome.QUARANTINED, startNanos);
        return IngestionOutcome.QUARANTINED;
      }

      UUID eventId = UUID.fromString(envelope.path("eventId").asString());
      String source = envelope.path("source").asString();
      int schemaVersion = envelope.path("schemaVersion").asInt();
      Instant occurredAt = Instant.parse(envelope.path("occurredAt").asString());
      Instant sentAt = JsonFieldReaders.instantOrNull(envelope, "sentAt");
      Instant occurredAtAdjusted = ClockAdjuster.adjust(source, occurredAt, sentAt, receivedAt);
      UUID actorRef = actorRefService.resolve(JsonFieldReaders.uuidOrNull(envelope, "actorId"));
      UUID tripId = JsonFieldReaders.uuidOrNull(envelope, "tripId");
      Long seq = envelope.hasNonNull("seq") ? envelope.get("seq").asLong() : null;
      String producer = JsonFieldReaders.textOrNull(envelope, "producer");
      UUID sessionId = JsonFieldReaders.uuidOrNull(envelope, "sessionId");
      String appVersion = JsonFieldReaders.textOrNull(envelope, "appVersion");
      String projectedJson = objectMapper.writeValueAsString(validation.projectedData());

      // Only run FactProjector when the raw insert actually created a row (inserted == 1).
      // Redelivered duplicates hit ON CONFLICT (event_id, occurred_at) DO NOTHING and return 0.
      int inserted = repository.insertRawEventIfAbsent(
          source,
          eventId,
          occurredAt,
          occurredAtAdjusted,
          receivedAt,
          eventType,
          schemaVersion,
          actorRef,
          tripId,
          seq,
          correlationId,
          producer,
          sessionId,
          appVersion,
          projectedJson);

      if (inserted == 0) {
        metrics.recordIngested(IngestionOutcome.DUPLICATE.name(), source, occurredAt);
        logOutcome(eventId.toString(), eventType, metadata, IngestionOutcome.DUPLICATE, startNanos);
        return IngestionOutcome.DUPLICATE;
      }

      factProjector.apply(
          eventType,
          tripId,
          actorRef,
          seq,
          occurredAtAdjusted,
          sessionId != null,
          validation.projectedData());
      metrics.recordIngested(IngestionOutcome.ACCEPTED.name(), source, occurredAt);
      logOutcome(eventId.toString(), eventType, metadata, IngestionOutcome.ACCEPTED, startNanos);
      return IngestionOutcome.ACCEPTED;
    } finally {
      if (previousCorrelationId == null) {
        MDC.remove(AnalyticsConstants.CORRELATION_ID_KEY);
      } else {
        MDC.put(AnalyticsConstants.CORRELATION_ID_KEY, previousCorrelationId);
      }
    }
  }

  private void logOutcome(
      String eventId,
      String eventType,
      EventMetadata metadata,
      IngestionOutcome outcome,
      long startNanos) {
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
    log.info(
        "eventId={} eventType={} topic={} partition={} offset={} key={} correlationId={} traceparent={} outcome={} durationMs={}",
        eventId,
        eventType,
        metadata.topic(),
        metadata.partition(),
        metadata.offset(),
        metadata.key(),
        metadata.correlationId(),
        metadata.traceparent(),
        outcome,
        durationMs);
  }
}
