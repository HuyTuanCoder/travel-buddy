package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The date rule alone: which status a trip should have at a given moment. */
class TripStatusRulesTest {

  private static final LocalDate START = LocalDate.of(2026, 11, 12);
  private static final LocalDate END = LocalDate.of(2026, 11, 16);

  private static ItineraryStatus at(ItineraryStatus status, String zone, String instant) {
    return TripStatusRules.nextStatus(status, START, END, zone, Instant.parse(instant));
  }

  @Test
  void anUpcomingTripStaysUpcomingUntilItsFirstDay() {
    assertEquals(ItineraryStatus.UPCOMING, at(ItineraryStatus.UPCOMING, "UTC", "2026-11-11T23:59:59Z"));
    assertEquals(ItineraryStatus.ONGOING, at(ItineraryStatus.UPCOMING, "UTC", "2026-11-12T00:00:00Z"));
  }

  @Test
  void aTripIsOngoingThroughItsLastDayAndCompletedTheNextMorning() {
    assertEquals(ItineraryStatus.ONGOING, at(ItineraryStatus.ONGOING, "UTC", "2026-11-16T23:59:59Z"));
    assertEquals(ItineraryStatus.COMPLETED, at(ItineraryStatus.ONGOING, "UTC", "2026-11-17T00:00:00Z"));
  }

  @Test
  void theTripsOwnTimezoneDecidesWhatTodayIs() {
    // 15:30 UTC on 11 November is already 00:30 on 12 November in Tokyo, but still 11 November in New York
    assertEquals(ItineraryStatus.ONGOING, at(ItineraryStatus.UPCOMING, "Asia/Tokyo", "2026-11-11T15:30:00Z"));
    assertEquals(ItineraryStatus.UPCOMING, at(ItineraryStatus.UPCOMING, "America/New_York", "2026-11-12T03:30:00Z"));
    // 16 November 23:30 in New York is 04:30 UTC on the 17th: UTC would say Completed, New York says Ongoing
    assertEquals(ItineraryStatus.ONGOING, at(ItineraryStatus.ONGOING, "America/New_York", "2026-11-17T04:30:00Z"));
  }

  @Test
  void anUpcomingTripWhoseDatesAllPassedGoesStraightToCompleted() {
    assertEquals(ItineraryStatus.COMPLETED, at(ItineraryStatus.UPCOMING, "UTC", "2026-12-30T10:00:00Z"));
  }

  @Test
  void neverMovesDraftCancelledOrCompletedTrips() {
    for (ItineraryStatus untouched : new ItineraryStatus[] {ItineraryStatus.DRAFT, ItineraryStatus.CANCELLED, ItineraryStatus.COMPLETED}) {
      assertEquals(untouched, at(untouched, "UTC", "2026-11-14T10:00:00Z"));
    }
  }

  @Test
  void neverMovesATripWithoutDates() {
    assertEquals(ItineraryStatus.UPCOMING,
        TripStatusRules.nextStatus(ItineraryStatus.UPCOMING, null, null, "UTC", Instant.parse("2026-11-14T10:00:00Z")));
  }

  @Test
  void anInvalidTimezoneIsReportedNotGuessed() {
    assertThrows(DateTimeException.class, () -> at(ItineraryStatus.UPCOMING, "Not/AZone", "2026-11-14T10:00:00Z"));
  }
}
