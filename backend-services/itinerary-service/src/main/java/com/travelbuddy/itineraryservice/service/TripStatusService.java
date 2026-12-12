package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;

/** Moves trips from Upcoming to Ongoing to Completed as their dates arrive. See {@link TripStatusRules}. */
@Service
public class TripStatusService {

  private static final Logger log = LoggerFactory.getLogger(TripStatusService.class);

  private final ItineraryRepository itineraryRepository;
  private final Clock clock;

  public TripStatusService(ItineraryRepository itineraryRepository, Clock clock) {
    this.itineraryRepository = itineraryRepository;
    this.clock = clock;
  }

  /**
   * Looks at every trip that could have started and moves the ones whose status is out of date.
   * Running it again right away changes nothing, so a repeated or overlapping run is harmless.
   *
   * @return how many trips changed status
   */
  @Transactional
  public int advanceStatuses() {
    Instant now = clock.instant();
    // Local dates differ from the UTC date by at most one day (zones run from UTC-12 to UTC+14), so a trip
    // that has started anywhere starts on or before UTC tomorrow. Each trip is then judged in its own zone.
    LocalDate latestPossibleStart = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1);

    int changed = 0;
    for (Itinerary trip : itineraryRepository.findByStatusInAndStartDateLessThanEqual(
        EnumSet.of(ItineraryStatus.UPCOMING, ItineraryStatus.ONGOING), latestPossibleStart)) {
      ItineraryStatus next;
      try {
        next = TripStatusRules.nextStatus(trip.getStatus(), trip.getStartDate(), trip.getEndDate(), trip.getTimezone(), now);
      } catch (DateTimeException e) {
        log.warn("[advanceStatuses] trip {} has an unusable timezone '{}', skipping", trip.getId(), trip.getTimezone());
        continue;
      }
      if (next != trip.getStatus()) {
        log.info("[advanceStatuses] trip {} {} -> {}", trip.getId(), trip.getStatus(), next);
        trip.setStatus(next);
        changed++;
      }
    }
    return changed;
  }
}
