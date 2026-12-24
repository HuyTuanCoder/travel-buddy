package com.travelbuddy.analyticsservice.consumer;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.metrics.AnalyticsMetrics;
import com.travelbuddy.analyticsservice.service.EventIngestionService;
import com.travelbuddy.analyticsservice.service.EventMetadata;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Kafka consumer group entry point for {@code analytics-service}.
 *
 * <p>Propagates {@code correlationId} and W3C {@code traceparent} headers into
 * {@link EventIngestionService} and acknowledges the Kafka offset strictly <em>after</em> the
 * database transaction commits. A crash between commit and ack triggers redelivery, which the
 * raw table's unique constraint turns into a no-op.
 */
@Component
public class AnalyticsKafkaListener {

  private final EventIngestionService ingestionService;
  private final AnalyticsMetrics metrics;

  public AnalyticsKafkaListener(EventIngestionService ingestionService, AnalyticsMetrics metrics) {
    this.ingestionService = ingestionService;
    this.metrics = metrics;
  }

  @KafkaListener(
      topics = {
          AnalyticsConstants.TRIP_EVENTS_TOPIC,
          AnalyticsConstants.EXPENSE_EVENTS_TOPIC,
          AnalyticsConstants.ACCOUNT_EVENTS_TOPIC,
          AnalyticsConstants.UI_EVENTS_TOPIC
      },
      groupId = "${spring.kafka.consumer.group-id:analytics-service}",
      containerFactory = "kafkaListenerContainerFactory",
      autoStartup = "${analytics.kafka.enabled:false}")
  public void onEvent(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
    EventMetadata metadata = new EventMetadata(
        record.topic(),
        record.partition(),
        record.offset(),
        record.key(),
        headerAsString(record, AnalyticsConstants.CORRELATION_ID_KEY),
        headerAsString(record, AnalyticsConstants.TRACEPARENT_HEADER),
        Instant.now());

    try {
      // Runs inside a @Transactional boundary; offset ack happens only after commit succeeds.
      ingestionService.ingestJson(record.value(), metadata);
      acknowledgment.acknowledge();
    } catch (RuntimeException ex) {
      metrics.recordIngestError(ex.getClass().getSimpleName());
      throw ex;
    }
  }

  private static String headerAsString(ConsumerRecord<String, String> record, String headerName) {
    Header header = record.headers().lastHeader(headerName);
    if (header == null || header.value() == null) {
      return null;
    }
    return new String(header.value(), StandardCharsets.UTF_8);
  }
}
