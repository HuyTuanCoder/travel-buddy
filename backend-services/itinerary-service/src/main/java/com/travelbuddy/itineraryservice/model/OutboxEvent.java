package com.travelbuddy.itineraryservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Durable event row written inside the same database transaction as an {@code itinerary} domain
 * mutation (transactional outbox pattern). A background relay publishes unsent rows to Kafka and
 * stamps {@code sent_at} strictly after broker acknowledgement.
 */
@Entity
@Table(
    name = "outbox",
    indexes = {
        @Index(name = "idx_outbox_unsent_created", columnList = "sent_at, created_at, id")
    })
public class OutboxEvent {

  @Id
  private UUID id;

  @Column(nullable = false, length = 128)
  private String topic;

  @Column(name = "partition_key", nullable = false, length = 128)
  private String partitionKey;

  @Column(name = "event_type", nullable = false, length = 128)
  private String eventType;

  @Column(name = "seq")
  private Long seq;

  @Column(nullable = false, columnDefinition = "text")
  private String payload;

  @Column(name = "correlation_id", length = 128)
  private String correlationId;

  @Column(name = "traceparent", length = 128)
  private String traceparent;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "sent_at")
  private Instant sentAt;

  @Column(nullable = false)
  private int attempts;

  public OutboxEvent() {
  }

  public OutboxEvent(
      UUID id,
      String topic,
      String partitionKey,
      String eventType,
      Long seq,
      String payload,
      String correlationId,
      String traceparent,
      Instant createdAt) {
    this.id = id;
    this.topic = topic;
    this.partitionKey = partitionKey;
    this.eventType = eventType;
    this.seq = seq;
    this.payload = payload;
    this.correlationId = correlationId;
    this.traceparent = traceparent;
    this.createdAt = createdAt;
  }

  public UUID getId() {
    return id;
  }

  public String getTopic() {
    return topic;
  }

  public String getPartitionKey() {
    return partitionKey;
  }

  public String getEventType() {
    return eventType;
  }

  public Long getSeq() {
    return seq;
  }

  public String getPayload() {
    return payload;
  }

  public String getCorrelationId() {
    return correlationId;
  }

  public String getTraceparent() {
    return traceparent;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getSentAt() {
    return sentAt;
  }

  public void setSentAt(Instant sentAt) {
    this.sentAt = sentAt;
  }

  public int getAttempts() {
    return attempts;
  }

  public void setAttempts(int attempts) {
    this.attempts = attempts;
  }
}
