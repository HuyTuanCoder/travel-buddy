package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.TripLifecycleRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link EventIngestionService} exercising real SQL transactions, unique
 * dedupe constraints, pseudonymous {@code actor_map}, fat-field stripping, per-trip {@code seq}
 * guards, and quarantine isolation across the API server events Travel Buddy already models.
 */
@SpringBootTest
class EventIngestionServiceIntegrationTest {

  private static final UUID ALICE = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID BOB = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private static final UUID TRIP_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final Instant T0 = Instant.parse("2026-12-20T14:00:00Z");

  @Autowired
  private EventIngestionService ingestionService;

  @Autowired
  private AnalyticsRepository repository;

  @Autowired
  private FactProjector factProjector;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void resetTables() {
    jdbcTemplate.update("DELETE FROM raw_server_events");
    jdbcTemplate.update("DELETE FROM raw_browser_events");
    jdbcTemplate.update("DELETE FROM quarantine");
    jdbcTemplate.update("DELETE FROM trip_lifecycle");
    jdbcTemplate.update("DELETE FROM user_day_activity");
    jdbcTemplate.update("DELETE FROM actor_map");
  }

  @Test
  void ingestsFullTripLifecycleStripsFatFieldsAndPseudonymisesActors() {
    EventMetadata meta = new EventMetadata("trip.events", 2, 10L, TRIP_ID.toString(), "corr-1", "00-abc", T0);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000001", "TripCreated", ALICE, TRIP_ID, 1L, T0,
        "{\"destinationCountry\":\"JP\",\"hasDates\":false,\"collaborationMode\":\"OPEN\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000002", "TripDatesChanged", ALICE, TRIP_ID, 2L, T0.plusSeconds(60),
        "{\"startDate\":\"2027-04-03\",\"endDate\":\"2027-04-07\",\"dayCount\":5}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000003", "StopAdded", ALICE, TRIP_ID, 3L, T0.plusSeconds(120),
        "{\"stopType\":\"ATTRACTION\",\"dayNumber\":1,\"origin\":\"MANUAL\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000004", "StopAdded", ALICE, TRIP_ID, 4L, T0.plusSeconds(180),
        "{\"stopType\":\"RESTAURANT\",\"dayNumber\":2,\"origin\":\"AI_DRAFT\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000005", "MemberInvited", ALICE, TRIP_ID, 5L, T0.plusSeconds(240),
        "{\"invitationId\":\"44444444-4444-4444-8444-444444444444\",\"inviteeId\":\"" + BOB
            + "\",\"role\":\"EDITOR\",\"method\":\"email\",\"tripTitle\":\"Kyoto in spring\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000006", "InvitationAccepted", BOB, TRIP_ID, 6L, T0.plusSeconds(300),
        "{\"invitationId\":\"44444444-4444-4444-8444-444444444444\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000007", "TripStatusChanged", ALICE, TRIP_ID, 7L, T0.plusSeconds(360),
        "{\"from\":\"DRAFT\",\"to\":\"ONGOING\",\"automatic\":false}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(ingestionService.ingestJson(event(
        "50000000-0000-4000-8000-000000000008", "ExpenseAdded", BOB, TRIP_ID, 8L, T0.plusSeconds(420),
        "{\"category\":\"FOOD\",\"currency\":\"JPY\",\"amountMinor\":480000,\"description\":\"Ramen\"}"), meta))
        .isEqualTo(IngestionOutcome.ACCEPTED);

    TripLifecycleRow lifecycle = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(lifecycle.lastSeq()).isEqualTo(8L);
    assertThat(lifecycle.destinationCountry()).isEqualTo("JP");
    assertThat(lifecycle.collaborationMode()).isEqualTo("OPEN");
    assertThat(lifecycle.createdAt()).isEqualTo(T0);
    assertThat(lifecycle.datedAt()).isEqualTo(T0.plusSeconds(60));
    assertThat(lifecycle.firstStopAt()).isEqualTo(T0.plusSeconds(120));
    assertThat(lifecycle.firstInviteAt()).isEqualTo(T0.plusSeconds(240));
    assertThat(lifecycle.secondMemberAt()).isEqualTo(T0.plusSeconds(300));
    assertThat(lifecycle.startedAt()).isEqualTo(T0.plusSeconds(360));
    assertThat(lifecycle.stopCount()).isEqualTo(2);
    assertThat(lifecycle.aiStopCount()).isEqualTo(1);
    assertThat(lifecycle.memberCount()).isEqualTo(2);

    // AN7: raw_server_events must never contain Alice's or Bob's real user_id
    Integer rawMatches = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM raw_server_events WHERE actor_ref IN (?, ?)",
        Integer.class, ALICE, BOB);
    assertThat(rawMatches).isZero();
    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM actor_map", Integer.class)).isEqualTo(2);

    // AN6 & privacy 4.5: neither tripTitle nor amountMinor may be persisted
    Integer leaked = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM raw_server_events WHERE CAST(data AS varchar) LIKE '%Kyoto%' OR CAST(data AS varchar) LIKE '%480000%'",
        Integer.class);
    assertThat(leaked).isZero();
  }

  @Test
  void duplicateRedeliveryDoesNotDoubleCountStops() {
    EventMetadata meta = EventMetadata.ofReceivedAt(T0);
    String stopEvent = event(
        "60000000-0000-4000-8000-000000000001", "StopAdded", ALICE, TRIP_ID, 1L, T0,
        "{\"stopType\":\"RESTAURANT\",\"dayNumber\":1,\"origin\":\"AI_DRAFT\"}");

    assertThat(ingestionService.ingestJson(stopEvent, meta)).isEqualTo(IngestionOutcome.ACCEPTED);
    assertThat(ingestionService.ingestJson(stopEvent, meta)).isEqualTo(IngestionOutcome.DUPLICATE);

    TripLifecycleRow lifecycle = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(lifecycle.stopCount()).isEqualTo(1);
    assertThat(lifecycle.aiStopCount()).isEqualTo(1);
    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM raw_server_events", Integer.class)).isEqualTo(1);
  }

  @Test
  void staleSequenceIsIgnoredAndSequenceGapIsCounted() {
    EventMetadata meta = EventMetadata.ofReceivedAt(T0);
    long gapsBefore = factProjector.sequenceGapCount();

    assertThat(ingestionService.ingestJson(event(
        "70000000-0000-4000-8000-000000000001", "CollaborationModeChanged", ALICE, TRIP_ID, 1L, T0,
        "{\"mode\":\"OPEN\"}"), meta)).isEqualTo(IngestionOutcome.ACCEPTED);

    // Jump from seq 1 -> seq 3 (gap)
    assertThat(ingestionService.ingestJson(event(
        "70000000-0000-4000-8000-000000000003", "CollaborationModeChanged", ALICE, TRIP_ID, 3L, T0.plusSeconds(20),
        "{\"mode\":\"REVIEW\"}"), meta)).isEqualTo(IngestionOutcome.ACCEPTED);

    // Delayed seq 2 arrives later: raw event is stored, lifecycle must not revert to OPEN
    assertThat(ingestionService.ingestJson(event(
        "70000000-0000-4000-8000-000000000002", "CollaborationModeChanged", ALICE, TRIP_ID, 2L, T0.plusSeconds(10),
        "{\"mode\":\"OPEN\"}"), meta)).isEqualTo(IngestionOutcome.ACCEPTED);

    TripLifecycleRow lifecycle = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(lifecycle.lastSeq()).isEqualTo(3L);
    assertThat(lifecycle.collaborationMode()).isEqualTo("REVIEW");
    assertThat(factProjector.sequenceGapCount()).isEqualTo(gapsBefore + 1);
  }

  @Test
  void invalidJsonAndSchemaViolationsQuarantineWithoutBlockingNextValidEvent() {
    EventMetadata meta = new EventMetadata("trip.events", 0, 1L, TRIP_ID.toString(), "corr-q", null, T0);

    assertThat(ingestionService.ingestJson("{not valid json", meta)).isEqualTo(IngestionOutcome.QUARANTINED);
    assertThat(ingestionService.ingestJson(event(
        "80000000-0000-4000-8000-000000000001", "StopAdded", ALICE, TRIP_ID, 1L, T0,
        "{\"dayNumber\":2,\"origin\":\"MANUAL\"}"), meta)).isEqualTo(IngestionOutcome.QUARANTINED);
    assertThat(ingestionService.ingestJson(event(
        "80000000-0000-4000-8000-000000000002", "UserRegistered", ALICE, null, null, T0,
        "{}"), meta)).isEqualTo(IngestionOutcome.ACCEPTED);

    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM quarantine", Integer.class)).isEqualTo(2);
    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM raw_server_events", Integer.class)).isEqualTo(1);
    assertThat(jdbcTemplate.queryForObject("SELECT event_count FROM user_day_activity", Integer.class)).isEqualTo(1);
  }

  @Test
  void restoresOuterMdcCorrelationIdAfterIngestion() {
    MDC.put(AnalyticsConstants.CORRELATION_ID_KEY, "outer-http-corr");
    try {
      EventMetadata meta = new EventMetadata("account.events", 0, 1L, ALICE.toString(), "inner-kafka-corr", null, T0);
      assertThat(ingestionService.ingestJson(event(
          "80000000-0000-4000-8000-000000000009", "UserRegistered", ALICE, null, null, T0, "{}"), meta))
          .isEqualTo(IngestionOutcome.ACCEPTED);
      assertThat(MDC.get(AnalyticsConstants.CORRELATION_ID_KEY)).isEqualTo("outer-http-corr");
    } finally {
      MDC.remove(AnalyticsConstants.CORRELATION_ID_KEY);
    }
  }

  private static String event(
      String eventId,
      String eventType,
      UUID actorId,
      UUID tripId,
      Long seq,
      Instant occurredAt,
      String dataJson) {
    String tripField = tripId == null ? "" : "\"tripId\":\"" + tripId + "\",";
    String seqField = seq == null ? "" : "\"seq\":" + seq + ",";
    return "{"
        + "\"eventId\":\"" + eventId + "\","
        + "\"eventType\":\"" + eventType + "\","
        + "\"schemaVersion\":1,"
        + "\"occurredAt\":\"" + occurredAt + "\","
        + "\"actorId\":\"" + actorId + "\","
        + tripField
        + seqField
        + "\"producer\":\"itinerary-service\","
        + "\"source\":\"server\","
        + "\"data\":" + dataJson
        + "}";
  }
}
