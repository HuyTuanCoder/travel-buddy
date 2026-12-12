package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** The status job against a real in-memory database with a clock held at one moment. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TripStatusService.class, TripStatusServicePersistenceTest.FixedClock.class})
class TripStatusServicePersistenceTest {

  /** 14 November 2026, 10:00 UTC: mid-trip for a 12-16 November trip. */
  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Autowired private TripStatusService service;
  @Autowired private EntityManager entityManager;

  private Itinerary trip(ItineraryStatus status, LocalDate start, LocalDate end) {
    Itinerary trip = new Itinerary();
    trip.setOwnerId("owner-1");
    trip.setTitle("Trip");
    trip.setTimezone("UTC");
    trip.setStatus(status);
    trip.setStartDate(start);
    trip.setEndDate(end);
    entityManager.persist(trip);
    return trip;
  }

  private ItineraryStatus statusOf(Itinerary trip) {
    entityManager.flush();
    entityManager.clear();
    return entityManager.find(Itinerary.class, trip.getId()).getStatus();
  }

  @Test
  void movesEachTripToTheStatusItsDatesCallFor() {
    Itinerary startsToday = trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 18));
    Itinerary startsLater = trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 22));
    Itinerary endedYesterday = trip(ItineraryStatus.ONGOING, LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 13));
    Itinerary stillRunning = trip(ItineraryStatus.ONGOING, LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));
    Itinerary draft = trip(ItineraryStatus.DRAFT, LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));
    Itinerary cancelled = trip(ItineraryStatus.CANCELLED, LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));
    Itinerary undated = trip(ItineraryStatus.UPCOMING, null, null);

    assertEquals(2, service.advanceStatuses());

    assertEquals(ItineraryStatus.ONGOING, statusOf(startsToday));
    assertEquals(ItineraryStatus.UPCOMING, statusOf(startsLater));
    assertEquals(ItineraryStatus.COMPLETED, statusOf(endedYesterday));
    assertEquals(ItineraryStatus.ONGOING, statusOf(stillRunning));
    assertEquals(ItineraryStatus.DRAFT, statusOf(draft));
    assertEquals(ItineraryStatus.CANCELLED, statusOf(cancelled));
    assertEquals(ItineraryStatus.UPCOMING, statusOf(undated));
  }

  @Test
  void runningItAgainChangesNothing() {
    trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 18));
    trip(ItineraryStatus.ONGOING, LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 13));

    assertEquals(2, service.advanceStatuses());
    entityManager.flush();
    assertEquals(0, service.advanceStatuses());
  }

  @Test
  void aTripWithAnUnusableTimezoneIsSkippedAndTheRestStillMove() {
    Itinerary broken = trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 18));
    broken.setTimezone("Not/AZone");
    Itinerary fine = trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 18));

    assertEquals(1, service.advanceStatuses());

    assertEquals(ItineraryStatus.UPCOMING, statusOf(broken));
    assertEquals(ItineraryStatus.ONGOING, statusOf(fine));
  }

  @Test
  void aTripThatStartsTomorrowInUtcCanAlreadyHaveStartedFurtherEast() {
    Itinerary kiribati = trip(ItineraryStatus.UPCOMING, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 18));
    kiribati.setTimezone("Pacific/Kiritimati"); // UTC+14: 10:00 UTC on the 14th is already 00:00 on the 15th there

    assertEquals(1, service.advanceStatuses());

    assertEquals(ItineraryStatus.ONGOING, statusOf(kiribati));
  }
}
