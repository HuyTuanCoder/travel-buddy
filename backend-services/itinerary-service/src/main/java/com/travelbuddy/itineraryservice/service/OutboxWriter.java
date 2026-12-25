package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.config.KafkaProducerConfig;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.OutboxEvent;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import com.travelbuddy.itineraryservice.repository.OutboxEventRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Appends domain event envelopes matching {@code shared-events/envelope.v1.json} into
 * {@code itinerary.outbox} inside the caller's database transaction.
 */
@Service
public class OutboxWriter {

  private static final String PRODUCER_NAME = "itinerary-service";
  private static final String SOURCE_SERVER = "server";
  private static final String MDC_CORRELATION_ID = "correlationId";
  private static final int SCHEMA_VERSION_1 = 1;

  private final ItineraryRepository itineraryRepository;
  private final OutboxEventRepository outboxRepository;
  private final ObjectMapper objectMapper;

  public OutboxWriter(
      ItineraryRepository itineraryRepository,
      OutboxEventRepository outboxRepository,
      ObjectMapper objectMapper) {
    this.itineraryRepository = itineraryRepository;
    this.outboxRepository = outboxRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * Acquires the trip row lock, increments {@code event_seq}, builds the canonical envelope JSON,
   * and writes an unsent {@link OutboxEvent} row inside the current transaction.
   *
   * @param tripId    itinerary UUID (also used as the Kafka partition key)
   * @param actorId   user UUID that performed the action (nullable for scheduler transitions)
   * @param eventType PascalCase event name matching {@code shared-events/schemas/<eventType>.v1.json}
   * @param data      event-specific payload fields
   * @return the persisted outbox row
   */
  @Transactional
  public OutboxEvent appendTripEvent(UUID tripId, String actorId, String eventType, Map<String, Object> data) {
    // Row lock serializes concurrent mutations on the same trip so event_seq stays strictly monotonic.
    Itinerary trip = itineraryRepository.findByIdForUpdate(tripId)
        .orElseThrow(() -> new IllegalStateException("Itinerary missing while writing outbox event: " + tripId));

    long nextSeq = trip.getEventSeq() + 1L;
    trip.setEventSeq(nextSeq);
    itineraryRepository.save(trip);

    UUID eventId = UUID.randomUUID();
    Instant now = Instant.now();
    String correlationId = MDC.get(MDC_CORRELATION_ID);

    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("eventId", eventId.toString());
    envelope.put("eventType", eventType);
    envelope.put("schemaVersion", SCHEMA_VERSION_1);
    envelope.put("occurredAt", now.toString());
    if (actorId != null && !actorId.isBlank()) {
      envelope.put("actorId", actorId);
    }
    envelope.put("tripId", tripId.toString());
    envelope.put("seq", nextSeq);
    if (correlationId != null && !correlationId.isBlank()) {
      envelope.put("correlationId", correlationId);
    }
    envelope.put("producer", PRODUCER_NAME);
    envelope.put("source", SOURCE_SERVER);
    envelope.put("data", data == null ? Map.of() : data);

    String payloadJson = objectMapper.writeValueAsString(envelope);
    OutboxEvent row = new OutboxEvent(
        eventId,
        KafkaProducerConfig.TRIP_EVENTS_TOPIC,
        tripId.toString(),
        eventType,
        nextSeq,
        payloadJson,
        correlationId,
        null,
        now);
    return outboxRepository.save(row);
  }
}
