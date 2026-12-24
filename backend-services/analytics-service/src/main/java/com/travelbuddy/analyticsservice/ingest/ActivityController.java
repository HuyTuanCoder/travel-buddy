package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.consumer.JsonFieldReaders;
import com.travelbuddy.analyticsservice.consumer.SchemaValidator;
import com.travelbuddy.analyticsservice.ingest.ActivityBatchResponse.RejectedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Browser activity ingest endpoint routed through {@code api-gateway} at {@code POST /activity}.
 *
 * <p>Enforces gateway-authenticated identity ({@code X-User-Id}), payload size (64 KiB) and batch
 * count (50) caps, per-user rate limiting, envelope checks, and synchronous broker confirmation
 * before returning {@code 202 Accepted}. Detailed payload validation happens once downstream in the
 * consumer so invalid payloads are quarantined instead of duplicating logic.
 */
@RestController
public class ActivityController {

  public static final int MAX_BODY_BYTES = 65_536;
  public static final int MAX_BATCH_EVENTS = 50;

  private static final Logger log = LoggerFactory.getLogger(ActivityController.class);
  private static final String RETRY_AFTER_SECONDS = "5";

  private final ObjectMapper objectMapper;
  private final SchemaValidator schemaValidator;
  private final UserRateLimiter rateLimiter;
  private final UiEventPublisher publisher;

  public ActivityController(
      ObjectMapper objectMapper,
      SchemaValidator schemaValidator,
      UserRateLimiter rateLimiter,
      UiEventPublisher publisher) {
    this.objectMapper = objectMapper;
    this.schemaValidator = schemaValidator;
    this.rateLimiter = rateLimiter;
    this.publisher = publisher;
  }

  @PostMapping("/activity")
  public ResponseEntity<?> ingest(
      @RequestHeader(value = AnalyticsConstants.USER_ID_HEADER, required = false) String userId,
      @RequestHeader(value = AnalyticsConstants.CORRELATION_ID_HEADER, required = false) String correlationId,
      @RequestHeader(value = AnalyticsConstants.TRACEPARENT_HEADER, required = false) String traceparent,
      @RequestBody byte[] rawBody) {

    if (userId == null || userId.isBlank()) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("error", "Missing " + AnalyticsConstants.USER_ID_HEADER + " header"));
    }
    if (rawBody.length > MAX_BODY_BYTES) {
      return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
          .body(Map.of("error", "Request body exceeds " + (MAX_BODY_BYTES / 1024) + " KiB limit"));
    }

    ActivityBatchRequest batch;
    try {
      batch = objectMapper.readValue(rawBody, ActivityBatchRequest.class);
    } catch (JacksonException ex) {
      return ResponseEntity.badRequest().body(Map.of("error", "Malformed JSON body"));
    }
    if (batch == null || batch.events() == null || batch.events().isEmpty()) {
      return ResponseEntity.badRequest().body(Map.of("error", "events must be a non-empty array"));
    }
    if (batch.events().size() > MAX_BATCH_EVENTS) {
      return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
          .body(Map.of("error", "Batch exceeds " + MAX_BATCH_EVENTS + " events limit"));
    }

    UserRateLimiter.Decision decision = rateLimiter.tryAcquire(userId, batch.events().size());
    if (!decision.allowed()) {
      return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
          .header(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()))
          .body(Map.of("error", "Rate limit exceeded (" + rateLimiter.maxEventsPerWindow() + " events/minute)"));
    }

    if (batch.droppedSinceLastBatch() != null && batch.droppedSinceLastBatch() > 0) {
      log.warn("Client queue dropped {} events before batch userId={}",
          batch.droppedSinceLastBatch(), userId);
    }

    List<RejectedEvent> rejected = new ArrayList<>();
    List<String> toPublish = validateAndStamp(batch.events(), userId, Instant.now(), rejected);

    for (String payload : toPublish) {
      try {
        publisher.publish(userId, payload, correlationId, traceparent);
      } catch (BrokerUnavailableException ex) {
        log.error("Failed to confirm ui.events publish userId={} error={}", userId, ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
            .body(Map.of("error", "Event broker unavailable; retry with the same eventIds"));
      }
    }

    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(new ActivityBatchResponse(toPublish.size(), rejected));
  }

  private List<String> validateAndStamp(
      List<JsonNode> events,
      String userId,
      Instant receivedAt,
      List<RejectedEvent> rejected) {
    List<String> toPublish = new ArrayList<>(events.size());
    for (JsonNode event : events) {
      String reason = checkEnvelope(event);
      if (reason != null) {
        String eventId = event != null && event.has("eventId") ? event.path("eventId").asString(null) : null;
        rejected.add(new RejectedEvent(eventId, reason));
        continue;
      }
      // Never trust browser-supplied identity or arrival timestamps.
      ObjectNode stamped = ((ObjectNode) event.deepCopy());
      stamped.put("actorId", userId);
      stamped.put("receivedAt", receivedAt.toString());
      stamped.put("source", AnalyticsConstants.SOURCE_BROWSER);
      toPublish.add(objectMapper.writeValueAsString(stamped));
    }
    return toPublish;
  }

  private String checkEnvelope(JsonNode event) {
    if (event == null || !event.isObject()) {
      return "event must be a JSON object";
    }
    String eventId = JsonFieldReaders.textOrNull(event, "eventId");
    if (eventId == null || !isUuid(eventId)) {
      return "invalid eventId";
    }
    String eventType = JsonFieldReaders.textOrNull(event, "eventType");
    int version = event.path("schemaVersion").asInt(1);
    if (eventType == null || !schemaValidator.schemaKeys().contains(eventType + ".v" + version)) {
      return "unknown eventType";
    }
    String occurredAt = JsonFieldReaders.textOrNull(event, "occurredAt");
    if (occurredAt == null || !isInstant(occurredAt)) {
      return "invalid occurredAt";
    }
    JsonNode data = event.get("data");
    if (data == null || !data.isObject()) {
      return "data must be an object";
    }
    return null;
  }

  private static boolean isUuid(String value) {
    try {
      UUID.fromString(value);
      return true;
    } catch (IllegalArgumentException ex) {
      return false;
    }
  }

  private static boolean isInstant(String value) {
    try {
      Instant.parse(value);
      return true;
    } catch (DateTimeParseException ex) {
      return false;
    }
  }
}
