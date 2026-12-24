package com.travelbuddy.analyticsservice.consumer;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.TripLifecycleRow;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end embedded Kafka test verifying header propagation, manual ack ordering, duplicate
 * idempotency, and malformed-JSON quarantine without blocking subsequent valid records.
 */
@SpringBootTest(properties = {
    "analytics.kafka.enabled=true",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
    "spring.kafka.consumer.group-id=analytics-service-test"
})
@EmbeddedKafka(
    partitions = 1,
    topics = {
        AnalyticsConstants.TRIP_EVENTS_TOPIC,
        AnalyticsConstants.EXPENSE_EVENTS_TOPIC,
        AnalyticsConstants.ACCOUNT_EVENTS_TOPIC,
        AnalyticsConstants.UI_EVENTS_TOPIC,
        AnalyticsConstants.DLT_TOPIC
    })
@DirtiesContext
class AnalyticsKafkaListenerTest {

  private static final UUID ALICE = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID TRIP_ID = UUID.fromString("99999999-9999-4999-8999-999999999999");

  @Autowired
  private KafkaTemplate<String, String> kafkaTemplate;

  @Autowired
  private AnalyticsRepository repository;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void clearTables() {
    jdbcTemplate.update("DELETE FROM raw_server_events");
    jdbcTemplate.update("DELETE FROM raw_browser_events");
    jdbcTemplate.update("DELETE FROM quarantine");
    jdbcTemplate.update("DELETE FROM trip_lifecycle");
    jdbcTemplate.update("DELETE FROM user_day_activity");
    jdbcTemplate.update("DELETE FROM actor_map");
  }

  @Test
  void consumesValidEventPropagatesHeadersDeduplicatesAndQuarantinesMalformedJson() throws Exception {
    String tripCreated = """
        {
          "eventId": "90000000-0000-4000-8000-000000000001",
          "eventType": "TripCreated",
          "schemaVersion": 1,
          "occurredAt": "2026-12-20T15:00:00Z",
          "actorId": "%s",
          "tripId": "%s",
          "seq": 1,
          "producer": "itinerary-service",
          "source": "server",
          "data": { "destinationCountry": "JP", "hasDates": true, "collaborationMode": "REVIEW" }
        }
        """.formatted(ALICE, TRIP_ID);

    // 1. Send malformed JSON first — must quarantine without blocking the partition.
    kafkaTemplate.send(AnalyticsConstants.TRIP_EVENTS_TOPIC, TRIP_ID.toString(), "{broken").get();

    // 2. Send TripCreated twice with correlationId + traceparent headers.
    sendWithHeaders(tripCreated, "corr-kafka-1", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    sendWithHeaders(tripCreated, "corr-kafka-1", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    // Poll with a deadline instead of a fixed sleep.
    waitUntil(Duration.ofSeconds(15), () ->
        count("raw_server_events") == 1 && count("quarantine") == 1);

    TripLifecycleRow lifecycle = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(lifecycle.destinationCountry()).isEqualTo("JP");
    assertThat(lifecycle.collaborationMode()).isEqualTo("REVIEW");
    assertThat(lifecycle.lastSeq()).isEqualTo(1L);

    String storedCorr = jdbcTemplate.queryForObject(
        "SELECT correlation_id FROM raw_server_events", String.class);
    assertThat(storedCorr).isEqualTo("corr-kafka-1");
  }

  private void sendWithHeaders(String payload, String correlationId, String traceparent) throws Exception {
    ProducerRecord<String, String> record = new ProducerRecord<>(
        AnalyticsConstants.TRIP_EVENTS_TOPIC, TRIP_ID.toString(), payload);
    record.headers().add(new RecordHeader("correlationId", correlationId.getBytes(StandardCharsets.UTF_8)));
    record.headers().add(new RecordHeader("traceparent", traceparent.getBytes(StandardCharsets.UTF_8)));
    kafkaTemplate.send(record).get();
  }

  private int count(String table) {
    Integer n = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    return n == null ? 0 : n;
  }

  private static void waitUntil(Duration timeout, java.util.function.BooleanSupplier condition)
      throws InterruptedException {
    Instant deadline = Instant.now().plus(timeout);
    while (Instant.now().isBefore(deadline)) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(100);
    }
    throw new AssertionError("Condition not met within " + timeout);
  }
}
