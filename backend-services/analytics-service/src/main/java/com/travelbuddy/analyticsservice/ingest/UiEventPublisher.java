package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.config.AnalyticsProperties;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Publishes validated browser activity envelopes to {@code ui.events}, keyed by {@code actorId},
 * and blocks up to {@link AnalyticsProperties#getAckTimeoutSeconds()} seconds for broker
 * acknowledgement ({@code acks=all}).
 */
@Component
public class UiEventPublisher {

  private final KafkaTemplate<String, String> kafkaTemplate;
  private final long ackTimeoutSeconds;

  public UiEventPublisher(KafkaTemplate<String, String> kafkaTemplate, AnalyticsProperties properties) {
    this.kafkaTemplate = kafkaTemplate;
    this.ackTimeoutSeconds = properties.getAckTimeoutSeconds();
  }

  /**
   * Sends one serialized browser event envelope and awaits Kafka confirmation.
   *
   * @param actorId       gateway-authenticated user ID used as the Kafka partition key
   * @param payloadJson   validated envelope JSON with stamped {@code actorId}, {@code receivedAt},
   *                      and {@code source="browser"}
   * @param correlationId optional correlation ID header
   * @param traceparent   optional W3C traceparent header
   * @throws BrokerUnavailableException if Kafka does not confirm storage before the ack timeout
   */
  public void publish(String actorId, String payloadJson, String correlationId, String traceparent) {
    ProducerRecord<String, String> record =
        new ProducerRecord<>(AnalyticsConstants.UI_EVENTS_TOPIC, actorId, payloadJson);
    if (correlationId != null && !correlationId.isBlank()) {
      record.headers().add(new RecordHeader(
          AnalyticsConstants.CORRELATION_ID_KEY, correlationId.getBytes(StandardCharsets.UTF_8)));
    }
    if (traceparent != null && !traceparent.isBlank()) {
      record.headers().add(new RecordHeader(
          AnalyticsConstants.TRACEPARENT_HEADER, traceparent.getBytes(StandardCharsets.UTF_8)));
    }

    try {
      // Wait for broker ack (publisher confirm equivalent) before returning 202 to the client.
      kafkaTemplate.send(record).get(ackTimeoutSeconds, TimeUnit.SECONDS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new BrokerUnavailableException("Interrupted while waiting for Kafka acknowledgement", ex);
    } catch (Exception ex) {
      throw new BrokerUnavailableException("Kafka failed to confirm ui.events publish", ex);
    }
  }
}
