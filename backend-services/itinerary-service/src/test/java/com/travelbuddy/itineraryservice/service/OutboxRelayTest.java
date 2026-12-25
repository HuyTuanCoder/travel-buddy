package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.model.OutboxEvent;
import com.travelbuddy.itineraryservice.repository.OutboxEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link OutboxRelay} stamps {@code sent_at} only after Kafka confirms storage, forwards
 * tracing headers, keeps failed rows unsent for retry, and restores thread interrupt flags.
 */
class OutboxRelayTest {

  private final OutboxEventRepository outboxRepository = mock(OutboxEventRepository.class);
  @SuppressWarnings("unchecked")
  private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
  private final OutboxRelay relay = new OutboxRelay(outboxRepository, kafkaTemplate);

  @Test
  @SuppressWarnings("unchecked")
  void stampsSentAtAndForwardsHeadersAfterBrokerAck() {
    OutboxEvent row = sampleEvent("corr-1", "00-trace");
    when(outboxRepository.claimUnsentBatch(any(Pageable.class))).thenReturn(List.of(row));
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

    int sent = relay.publishBatch();

    assertEquals(1, sent);
    assertNotNull(row.getSentAt());
    assertEquals(0, row.getAttempts());

    ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
    verify(kafkaTemplate).send(captor.capture());
    assertEquals("trip.events", captor.getValue().topic());
    assertEquals(row.getPartitionKey(), captor.getValue().key());
    assertEquals("corr-1", headerValue(captor.getValue(), "correlationId"));
    assertEquals("00-trace", headerValue(captor.getValue(), "traceparent"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void leavesSentAtNullAndBumpsAttemptsOnBrokerTimeout() throws Exception {
    OutboxEvent row = sampleEvent(null, "  ");
    CompletableFuture<SendResult<String, String>> failing = mock(CompletableFuture.class);
    when(failing.get(anyLong(), any(TimeUnit.class))).thenThrow(new TimeoutException("down"));
    when(outboxRepository.claimUnsentBatch(any(Pageable.class))).thenReturn(List.of(row));
    when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failing);

    int sent = relay.publishBatch();

    assertEquals(0, sent);
    assertNull(row.getSentAt());
    assertEquals(1, row.getAttempts());
    verify(outboxRepository).save(row);
  }

  @Test
  @SuppressWarnings("unchecked")
  void restoresInterruptFlagAndStopsBatchWhenInterrupted() throws Exception {
    OutboxEvent first = sampleEvent(null, null);
    OutboxEvent second = sampleEvent(null, null);
    CompletableFuture<SendResult<String, String>> interrupted = mock(CompletableFuture.class);
    when(interrupted.get(anyLong(), any(TimeUnit.class))).thenThrow(new InterruptedException("stop"));
    when(outboxRepository.claimUnsentBatch(any(Pageable.class))).thenReturn(List.of(first, second));
    when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(interrupted);

    try {
      assertEquals(0, relay.publishBatch());
      assertTrue(Thread.currentThread().isInterrupted());
      assertNull(first.getSentAt());
      assertEquals(1, first.getAttempts());
      assertEquals(0, second.getAttempts());
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void purgeSentEventsDelegatesWithSevenDayCutoff() {
    when(outboxRepository.deleteSentBefore(any(Instant.class))).thenReturn(4);

    assertEquals(4, relay.purgeSentEvents());
    verify(outboxRepository).deleteSentBefore(any(Instant.class));
  }

  private static OutboxEvent sampleEvent(String correlationId, String traceparent) {
    return new OutboxEvent(
        UUID.randomUUID(),
        "trip.events",
        UUID.randomUUID().toString(),
        "StopAdded",
        1L,
        "{\"eventType\":\"StopAdded\"}",
        correlationId,
        traceparent,
        Instant.now());
  }

  private static String headerValue(ProducerRecord<String, String> record, String key) {
    Header header = record.headers().lastHeader(key);
    return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
  }
}
