package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.config.KafkaProducerConfig;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.OutboxEvent;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import com.travelbuddy.itineraryservice.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link OutboxWriter} locks the trip row to assign consecutive {@code event_seq} values
 * and emits canonical {@code shared-events/envelope.v1.json} payloads.
 */
class OutboxWriterTest {

  private final ItineraryRepository itineraryRepository = mock(ItineraryRepository.class);
  private final OutboxEventRepository outboxRepository = mock(OutboxEventRepository.class);
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final OutboxWriter writer = new OutboxWriter(itineraryRepository, outboxRepository, objectMapper);

  @Test
  void incrementsTripSeqAndWritesCanonicalEnvelopeWithCorrelationId() {
    UUID tripId = UUID.randomUUID();
    String actorId = UUID.randomUUID().toString();
    Itinerary trip = new Itinerary();
    trip.setId(tripId);
    trip.setEventSeq(3L);

    when(itineraryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(trip));
    when(outboxRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

    MDC.put("correlationId", "corr-outbox-1");
    try {
      OutboxEvent saved = writer.appendTripEvent(
          tripId, actorId, "StopAdded", Map.of("stopType", "RESTAURANT", "dayNumber", 2, "origin", "MANUAL"));

      assertEquals(4L, trip.getEventSeq());
      verify(itineraryRepository).save(trip);
      assertEquals(KafkaProducerConfig.TRIP_EVENTS_TOPIC, saved.getTopic());
      assertEquals(tripId.toString(), saved.getPartitionKey());
      assertEquals(4L, saved.getSeq());
      assertEquals("corr-outbox-1", saved.getCorrelationId());
      assertNull(saved.getSentAt());

      JsonNode json = objectMapper.readTree(saved.getPayload());
      assertEquals(saved.getId().toString(), json.path("eventId").asString());
      assertEquals("StopAdded", json.path("eventType").asString());
      assertEquals(1, json.path("schemaVersion").asInt());
      assertEquals(actorId, json.path("actorId").asString());
      assertEquals(tripId.toString(), json.path("tripId").asString());
      assertEquals(4L, json.path("seq").asLong());
      assertEquals("corr-outbox-1", json.path("correlationId").asString());
      assertEquals("itinerary-service", json.path("producer").asString());
      assertEquals("server", json.path("source").asString());
      assertEquals("RESTAURANT", json.path("data").path("stopType").asString());
      assertNotNull(json.path("occurredAt").asString());
    } finally {
      MDC.remove("correlationId");
    }
  }

  @Test
  void omitsOptionalActorAndCorrelationWhenNullAndDefaultsDataToEmptyObject() {
    UUID tripId = UUID.randomUUID();
    Itinerary trip = new Itinerary();
    trip.setId(tripId);
    trip.setEventSeq(0L);

    when(itineraryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(trip));
    when(outboxRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

    OutboxEvent saved = writer.appendTripEvent(tripId, "  ", "TripDeleted", null);
    JsonNode json = objectMapper.readTree(saved.getPayload());

    assertEquals(1L, saved.getSeq());
    assertFalse(json.has("actorId"));
    assertFalse(json.has("correlationId"));
    assertEquals("{}", json.path("data").toString());
  }

  @Test
  void throwsWhenTripDoesNotExist() {
    UUID tripId = UUID.randomUUID();
    when(itineraryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.empty());

    assertThrows(IllegalStateException.class,
        () -> writer.appendTripEvent(tripId, "actor", "TripCreated", Map.of()));
    verify(outboxRepository, never()).save(any());
  }
}
