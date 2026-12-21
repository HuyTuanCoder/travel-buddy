package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.config.KafkaConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Publishes validated browser activity envelopes to {@code ui.events}, keyed by {@code actorId},
 * and blocks up to 5 seconds for broker acknowledgement ({@code acks=all}).
 */
@Component
public class UiEventPublisher {

  private static final long ACK_TIMEOUT_SECONDS = 5L;

  private final KafkaTemplate<String, String> kafkaTemplate;

  public UiEventPublisher(KafkaTemplate<String, String> kafkaTemplate) {
    this.kafkaTemplate = kafkaTemplate;
  }

  /**
   * Sends one serialized browser event envelope and awaits Kafka confirmation.
   *
   * @param actorId       gateway-authenticated user ID used as the Kafka partition key
   * @param payloadJson   validated envelope JSON with stamped {@code actorId}, {@code receivedAt},
   *                      and {@code source="browser"}
   * @param correlationId optional correlation ID header
   * @param traceparent   optional W3C traceparent header
   * @throws BrokerUnavailableException if Kafka does not confirm storage within 5 seconds
   */
  public void publish(String actorId, String payloadJson, String correlationId, String traceparent) {
    ProducerRecord<String, String> record =
        new ProducerRecord<>(KafkaConfig.UI_EVENTS_TOPIC, actorId, payloadJson);
    if (correlationId != null && !correlationId.isBlank()) {
      record.headers().add(new RecordHeader("correlationId", correlationId.getBytes(StandardCharsets.UTF_8)));
    }
    if (traceparent != null && !traceparent.isBlank()) {
      record.headers().add(new RecordHeader("traceparent", traceparent.getBytes(StandardCharsets.UTF_8)));
    }

    try {
      // Wait for broker ack (publisher confirm equivalent) before returning 202 to the client.
      kafkaTemplate.send(record).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new BrokerUnavailableException("Interrupted while waiting for Kafka acknowledgement", ex);
    } catch (Exception ex) {
      throw new BrokerUnavailableException("Kafka failed to confirm ui.events publish", ex);
    }
  }
}
