package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.model.OutboxEvent;
import com.travelbuddy.itineraryservice.repository.OutboxEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Polling publisher that relays unsent {@code itinerary.outbox} rows to Kafka in order, stamps
 * {@code sent_at} only after broker acknowledgement, and prunes rows older than 7 days.
 */
@Component
@ConditionalOnProperty(name = "itinerary.outbox.enabled", havingValue = "true")
public class OutboxRelay {

  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
  private static final int DEFAULT_BATCH_SIZE = 50;
  private static final long ACK_TIMEOUT_SECONDS = 5L;
  private static final Duration SENT_RETENTION = Duration.ofDays(7);

  private final OutboxEventRepository outboxRepository;
  private final KafkaTemplate<String, String> kafkaTemplate;

  public OutboxRelay(OutboxEventRepository outboxRepository, KafkaTemplate<String, String> kafkaTemplate) {
    this.outboxRepository = outboxRepository;
    this.kafkaTemplate = kafkaTemplate;
  }

  /**
   * Claims up to 50 unsent rows using {@code FOR UPDATE SKIP LOCKED}, publishes each sequentially,
   * and stamps {@code sent_at} only when Kafka confirms durable storage.
   *
   * @return number of rows acknowledged by Kafka during this poll
   */
  @Scheduled(fixedDelayString = "${itinerary.outbox.poll-ms:500}")
  @Transactional
  public int publishBatch() {
    List<OutboxEvent> batch = outboxRepository.claimUnsentBatch(PageRequest.of(0, DEFAULT_BATCH_SIZE));
    int sentCount = 0;

    for (OutboxEvent event : batch) {
      ProducerRecord<String, String> record =
          new ProducerRecord<>(event.getTopic(), event.getPartitionKey(), event.getPayload());
      addHeaderIfPresent(record, "correlationId", event.getCorrelationId());
      addHeaderIfPresent(record, "traceparent", event.getTraceparent());

      try {
        // Wait for broker confirmation before stamping sent_at; a crash before commit simply re-sends
        // and downstream idempotent consumers absorb the duplicate.
        kafkaTemplate.send(record).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        event.setSentAt(Instant.now());
        sentCount++;
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        event.setAttempts(event.getAttempts() + 1);
        log.warn("Outbox relay interrupted while publishing eventId={} seq={}", event.getId(), event.getSeq());
        break;
      } catch (Exception ex) {
        event.setAttempts(event.getAttempts() + 1);
        log.error("Outbox publish failed eventId={} topic={} seq={} attempts={} error={}",
            event.getId(), event.getTopic(), event.getSeq(), event.getAttempts(), ex.getMessage());
      }
      outboxRepository.save(event);
    }

    return sentCount;
  }

  /** Deletes rows whose {@code sent_at} timestamp is older than 7 days. */
  @Scheduled(cron = "${itinerary.outbox.cleanup-cron:0 0 3 * * *}")
  @Transactional
  public int purgeSentEvents() {
    return outboxRepository.deleteSentBefore(Instant.now().minus(SENT_RETENTION));
  }

  private static void addHeaderIfPresent(ProducerRecord<String, String> record, String key, String value) {
    if (value != null && !value.isBlank()) {
      record.headers().add(new RecordHeader(key, value.getBytes(StandardCharsets.UTF_8)));
    }
  }
}
