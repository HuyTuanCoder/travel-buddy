package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.metrics.AnalyticsMetrics;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.TripLifecycleRow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests covering edge branches in {@link FactProjector}: null actor/trip handling, missing
 * lifecycle row failure, floor bounds on removals, status transitions, earliest-milestone guards,
 * and default pass-through events.
 */
class FactProjectorTest {

  private static final UUID TRIP_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final UUID ACTOR_REF = UUID.fromString("44444444-4444-4444-8444-444444444444");
  private static final Instant T0 = Instant.parse("2026-12-21T10:00:00Z");

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AnalyticsRepository repository = mock(AnalyticsRepository.class);
  private final AnalyticsMetrics metrics = new AnalyticsMetrics(new SimpleMeterRegistry());
  private final FactProjector projector = new FactProjector(repository, metrics);

  @Test
  void skipsUserDayActivityWhenActorRefIsNullAndReturnsEarlyWhenTripIdIsNull() throws Exception {
    projector.apply("UserRegistered", null, null, null, T0, false, objectMapper.readTree("{}"));

    verify(repository, never()).recordUserDayActivity(any(), any(), any(), eq(false));
    verify(repository, never()).ensureTripLifecycle(any());
  }

  @Test
  void recordsUserDayActivityAndReturnsEarlyForNonTripEvent() throws Exception {
    projector.apply("UserRegistered", null, ACTOR_REF, null, T0, true, objectMapper.readTree("{}"));

    verify(repository).recordUserDayActivity(ACTOR_REF, LocalDate.of(2026, 12, 21), T0, true);
    verify(repository, never()).ensureTripLifecycle(any());
  }

  @Test
  void throwsWhenTripLifecycleRowCannotBeLoadedAfterEnsure() throws Exception {
    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() ->
        projector.apply("TripCreated", TRIP_ID, ACTOR_REF, 1L, T0, false, objectMapper.readTree("{}")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(TRIP_ID.toString());
  }

  @Test
  void projectsTripCreatedWithDatesRemovalsWithFloorsDeletedAndCompletedStatus() throws Exception {
    TripLifecycleRow empty = emptyRow(0L);
    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(empty));

    projector.apply(
        "TripCreated", TRIP_ID, null, 1L, T0, false,
        objectMapper.readTree("{\"hasDates\":true,\"collaborationMode\":42,\"destinationCountry\":\"FR\"}"));
    TripLifecycleRow afterCreate = captureUpdated();
    assertThat(afterCreate.createdAt()).isEqualTo(T0);
    assertThat(afterCreate.datedAt()).isEqualTo(T0);
    assertThat(afterCreate.collaborationMode()).isEqualTo("OPEN");
    assertThat(afterCreate.destinationCountry()).isEqualTo("FR");

    // Removal events clamp counts at their domain floors (stops >= 0, members >= 1).
    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(afterCreate));
    projector.apply("StopRemoved", TRIP_ID, null, 2L, T0.plusSeconds(10), false, objectMapper.readTree("{}"));
    TripLifecycleRow afterStopRemoved = captureUpdated(2);
    assertThat(afterStopRemoved.stopCount()).isZero();

    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(afterStopRemoved));
    projector.apply("MemberRemoved", TRIP_ID, null, 3L, T0.plusSeconds(20), false, objectMapper.readTree("{}"));
    TripLifecycleRow afterMemberRemoved = captureUpdated(3);
    assertThat(afterMemberRemoved.memberCount()).isEqualTo(1);

    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(afterMemberRemoved));
    projector.apply(
        "TripStatusChanged", TRIP_ID, null, 4L, T0.plusSeconds(30), false,
        objectMapper.readTree("{\"to\":\"COMPLETED\"}"));
    TripLifecycleRow afterCompleted = captureUpdated(4);
    assertThat(afterCompleted.completedAt()).isEqualTo(T0.plusSeconds(30));

    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(afterCompleted));
    projector.apply(
        "TripStatusChanged", TRIP_ID, null, 5L, T0.plusSeconds(40), false,
        objectMapper.readTree("{\"to\":\"ARCHIVED\"}"));
    TripLifecycleRow afterUnknownStatus = captureUpdated(5);
    assertThat(afterUnknownStatus.startedAt()).isNull();
    assertThat(afterUnknownStatus.completedAt()).isEqualTo(T0.plusSeconds(30));

    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(afterUnknownStatus));
    projector.apply("TripDeleted", TRIP_ID, null, 6L, T0.plusSeconds(50), false, objectMapper.readTree("{}"));
    TripLifecycleRow afterDeleted = captureUpdated(6);
    assertThat(afterDeleted.deletedAt()).isEqualTo(T0.plusSeconds(50));
  }

  @Test
  void preservesEarlierMilestoneAndAdvancesLastSeqForUnhandledEventAndNullSeq() throws Exception {
    TripLifecycleRow seeded = new TripLifecycleRow(
        TRIP_ID, 2L, T0, T0, null, null, null, null, null, null, 1, 0, 1, "OPEN", "JP");
    when(repository.findTripLifecycle(TRIP_ID)).thenReturn(Optional.of(seeded));

    // Later TripDatesChanged must not push datedAt forward; seq=null leaves lastSeq unchanged.
    projector.apply("TripDatesChanged", TRIP_ID, null, null, T0.plusSeconds(120), false, objectMapper.readTree("{}"));
    TripLifecycleRow afterLaterDates = captureUpdated();
    assertThat(afterLaterDates.datedAt()).isEqualTo(T0);
    assertThat(afterLaterDates.lastSeq()).isEqualTo(2L);

    // Unhandled event type still advances lastSeq without mutating counters or milestones.
    projector.apply("ExpenseAdded", TRIP_ID, null, 3L, T0.plusSeconds(180), false, objectMapper.readTree("{}"));
    TripLifecycleRow afterDefault = captureUpdated(2);
    assertThat(afterDefault.lastSeq()).isEqualTo(3L);
    assertThat(afterDefault.stopCount()).isEqualTo(1);
    assertThat(afterDefault.destinationCountry()).isEqualTo("JP");
  }

  private TripLifecycleRow captureUpdated() {
    return captureUpdated(1);
  }

  private TripLifecycleRow captureUpdated(int times) {
    ArgumentCaptor<TripLifecycleRow> captor = ArgumentCaptor.forClass(TripLifecycleRow.class);
    verify(repository, org.mockito.Mockito.times(times)).updateTripLifecycle(captor.capture(), any());
    return captor.getValue();
  }

  private static TripLifecycleRow emptyRow(long lastSeq) {
    return new TripLifecycleRow(
        TRIP_ID, lastSeq, null, null, null, null, null, null, null, null, 0, 0, 1, "OPEN", null);
  }
}
