package com.travelbuddy.analyticsservice.service;

import java.time.Instant;

/**
 * Transport metadata carried alongside an incoming event (for example from Kafka record headers).
 *
 * @param topic         originating Kafka topic (nullable for non-Kafka replays)
 * @param partition     Kafka partition index (nullable)
 * @param offset        Kafka record offset (nullable)
 * @param key           Kafka partition key, typically {@code tripId} or {@code actorId} (nullable)
 * @param correlationId cross-service correlation ID header (nullable)
 * @param traceparent   W3C traceparent header for distributed trace continuity (nullable)
 * @param receivedAt    server timestamp when the event entered ingestion
 */
public record EventMetadata(
    String topic,
    Integer partition,
    Long offset,
    String key,
    String correlationId,
    String traceparent,
    Instant receivedAt) {

  public static EventMetadata ofReceivedAt(Instant receivedAt) {
    return new EventMetadata(null, null, null, null, null, null, receivedAt);
  }
}
