package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.config.AnalyticsProperties;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.TripLifecycleRow;
import com.travelbuddy.analyticsservice.service.QuarantineReplayService.ReplayReport;
import com.travelbuddy.analyticsservice.service.RebuildService.RebuildReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Kappa fact rebuilds match live state and quarantine replay marks recovered rows
 * without duplicating already-accepted events.
 */
@SpringBootTest
class RebuildAndReplayIntegrationTest {

  private static final UUID ALICE = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID TRIP_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
  private static final Instant T0 = Instant.parse("2026-12-21T01:00:00Z");

  @Autowired
  private EventIngestionService ingestionService;

  @Autowired
  private RebuildService rebuildService;

  @Autowired
  private QuarantineReplayService replayService;

  @Autowired
  private AnalyticsRepository repository;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Autowired
  private FactProjector factProjector;

  @Autowired
  private tools.jackson.databind.ObjectMapper objectMapper;

  @BeforeEach
  void clearTables() {
    jdbcTemplate.update("DELETE FROM raw_server_events");
    jdbcTemplate.update("DELETE FROM raw_browser_events");
    jdbcTemplate.update("DELETE FROM quarantine");
    jdbcTemplate.update("DELETE FROM trip_lifecycle");
    jdbcTemplate.update("DELETE FROM user_day_activity");
    jdbcTemplate.update("DELETE FROM actor_map");
  }

  @Test
  void rebuildReproducesIdenticalTripLifecycleAndEventCounts() {
    EventMetadata meta = EventMetadata.ofReceivedAt(T0);

    ingestionService.ingestJson("""
        {"eventId":"a0000000-0000-4000-8000-000000000001","eventType":"TripCreated","schemaVersion":1,"occurredAt":"2026-12-21T01:00:00Z","actorId":"%s","tripId":"%s","seq":1,"producer":"itinerary-service","source":"server","data":{"destinationCountry":"JP","hasDates":true,"collaborationMode":"OPEN"}}
        """.formatted(ALICE, TRIP_ID), meta);
    ingestionService.ingestJson("""
        {"eventId":"a0000000-0000-4000-8000-000000000002","eventType":"StopAdded","schemaVersion":1,"occurredAt":"2026-12-21T01:01:00Z","actorId":"%s","tripId":"%s","seq":2,"producer":"itinerary-service","source":"server","data":{"stopType":"ATTRACTION","dayNumber":1,"origin":"AI_DRAFT"}}
        """.formatted(ALICE, TRIP_ID), meta);

    // Corrupt derived table on purpose to prove rebuild restores truth strictly from raw_events.
    jdbcTemplate.update("UPDATE trip_lifecycle SET stop_count = 99, ai_stop_count = 99");

    RebuildReport report = rebuildService.rebuildFacts();

    assertThat(report.eventsReplayed()).isEqualTo(2);
    assertThat(report.countsMatch()).isTrue();
    TripLifecycleRow rebuilt = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(rebuilt.stopCount()).isEqualTo(1);
    assertThat(rebuilt.aiStopCount()).isEqualTo(1);
    assertThat(rebuilt.lastSeq()).isEqualTo(2L);
    assertThat(rebuilt.destinationCountry()).isEqualTo("JP");
  }

  @Test
  void quarantineReplayAcceptsRecoveredPayloadsAndMarksReplayedAt() {
    String validPayload = """
        {"eventId":"b0000000-0000-4000-8000-000000000001","eventType":"UserRegistered","schemaVersion":1,"occurredAt":"2026-12-21T01:00:00Z","actorId":"%s","producer":"auth-service","source":"server","data":{}}
        """.formatted(ALICE);
    repository.insertQuarantine("account.events", "UserRegistered", "schema bug fixed", validPayload, T0);
    repository.insertQuarantine("account.events", "BadEvent", "schema bug fixed", "{broken", T0);

    ReplayReport report = replayService.replayByReason("schema bug fixed");

    assertThat(report.attempted()).isEqualTo(2);
    assertThat(report.accepted()).isEqualTo(1);
    assertThat(report.stillInvalid()).isEqualTo(1);
    assertThat(jdbcTemplate.queryForObject(
        "SELECT count(*) FROM quarantine WHERE replayed_at IS NOT NULL", Integer.class)).isEqualTo(1);
  }

  @Test
  void rebuildPaginatesAcrossTiedOccurredAtTimestampsWithoutSkippingOrDuplicating() {
    EventMetadata meta = EventMetadata.ofReceivedAt(T0);

    // Three events share the exact same occurredAt to exercise (occurred_at, event_id) keyset paging.
    ingestionService.ingestJson("""
        {"eventId":"c0000000-0000-4000-8000-000000000001","eventType":"TripCreated","schemaVersion":1,"occurredAt":"2026-12-21T01:00:00Z","actorId":"%s","tripId":"%s","seq":1,"producer":"itinerary-service","source":"server","data":{"destinationCountry":"IT","hasDates":false,"collaborationMode":"OPEN"}}
        """.formatted(ALICE, TRIP_ID), meta);
    ingestionService.ingestJson("""
        {"eventId":"c0000000-0000-4000-8000-000000000002","eventType":"StopAdded","schemaVersion":1,"occurredAt":"2026-12-21T01:00:00Z","actorId":"%s","tripId":"%s","seq":2,"producer":"itinerary-service","source":"server","data":{"stopType":"ATTRACTION","dayNumber":1,"origin":"MANUAL"}}
        """.formatted(ALICE, TRIP_ID), meta);
    ingestionService.ingestJson("""
        {"eventId":"c0000000-0000-4000-8000-000000000003","eventType":"StopAdded","schemaVersion":1,"occurredAt":"2026-12-21T01:00:00Z","actorId":"%s","tripId":"%s","seq":3,"producer":"itinerary-service","source":"server","data":{"stopType":"RESTAURANT","dayNumber":1,"origin":"AI_DRAFT"}}
        """.formatted(ALICE, TRIP_ID), meta);

    AnalyticsProperties smallPage = new AnalyticsProperties();
    smallPage.setRebuildPageSize(1);
    RebuildService pagedRebuilder = new RebuildService(repository, factProjector, objectMapper, smallPage);

    RebuildReport report = pagedRebuilder.rebuildFacts();

    assertThat(report.eventsReplayed()).isEqualTo(3);
    assertThat(report.countsMatch()).isTrue();
    TripLifecycleRow rebuilt = repository.findTripLifecycle(TRIP_ID).orElseThrow();
    assertThat(rebuilt.stopCount()).isEqualTo(2);
    assertThat(rebuilt.aiStopCount()).isEqualTo(1);
    assertThat(rebuilt.lastSeq()).isEqualTo(3L);
  }
}
