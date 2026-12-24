package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.config.AnalyticsProperties;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link UiEventPublisher} keys records by {@code actorId}, forwards optional tracing
 * headers only when populated, and translates broker/timeout/interrupt failures into
 * {@link BrokerUnavailableException}.
 */
class UiEventPublisherTest {

  @SuppressWarnings("unchecked")
  private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
  private final UiEventPublisher publisher = new UiEventPublisher(kafkaTemplate, new AnalyticsProperties());

  @Test
  @SuppressWarnings("unchecked")
  void publishesToUiEventsWithActorKeyAndTracingHeaders() {
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

    publisher.publish("actor-1", "{\"ok\":true}", "corr-42", "00-trace-01");

    ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
    verify(kafkaTemplate).send(captor.capture());

    ProducerRecord<String, String> record = captor.getValue();
    assertThat(record.topic()).isEqualTo(AnalyticsConstants.UI_EVENTS_TOPIC);
    assertThat(record.key()).isEqualTo("actor-1");
    assertThat(record.value()).isEqualTo("{\"ok\":true}");
    assertThat(headerValue(record, "correlationId")).isEqualTo("corr-42");
    assertThat(headerValue(record, "traceparent")).isEqualTo("00-trace-01");
  }

  @Test
  @SuppressWarnings("unchecked")
  void omitsBlankAndNullTracingHeaders() {
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

    publisher.publish("actor-2", "{}", null, "   ");
    publisher.publish("actor-3", "{}", "   ", null);

    ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
    verify(kafkaTemplate, org.mockito.Mockito.times(2)).send(captor.capture());

    for (ProducerRecord<String, String> record : captor.getAllValues()) {
      assertThat(record.headers().lastHeader("correlationId")).isNull();
      assertThat(record.headers().lastHeader("traceparent")).isNull();
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void wrapsExecutionAndTimeoutFailuresInBrokerUnavailableException() throws Exception {
    CompletableFuture<SendResult<String, String>> failingFuture = mock(CompletableFuture.class);
    when(failingFuture.get(anyLong(), any(TimeUnit.class)))
        .thenThrow(new TimeoutException("timed out"));
    when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failingFuture);

    assertThatThrownBy(() -> publisher.publish("actor-1", "{}", "corr-1", null))
        .isInstanceOf(BrokerUnavailableException.class)
        .hasCauseInstanceOf(TimeoutException.class);

    when(failingFuture.get(anyLong(), any(TimeUnit.class)))
        .thenThrow(new ExecutionException(new RuntimeException("broker down")));

    assertThatThrownBy(() -> publisher.publish("actor-1", "{}", "corr-1", null))
        .isInstanceOf(BrokerUnavailableException.class)
        .hasCauseInstanceOf(ExecutionException.class);
  }

  @Test
  @SuppressWarnings("unchecked")
  void restoresInterruptFlagWhenInterruptedWaitingForAck() throws Exception {
    CompletableFuture<SendResult<String, String>> interruptedFuture = mock(CompletableFuture.class);
    when(interruptedFuture.get(anyLong(), any(TimeUnit.class)))
        .thenThrow(new InterruptedException("stopped"));
    when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(interruptedFuture);

    try {
      assertThatThrownBy(() -> publisher.publish("actor-1", "{}", "corr-1", null))
          .isInstanceOf(BrokerUnavailableException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      // Clear interrupt flag so subsequent tests on this worker thread start clean.
      Thread.interrupted();
    }
  }

  private static String headerValue(ProducerRecord<String, String> record, String name) {
    Header header = record.headers().lastHeader(name);
    return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
  }
}
