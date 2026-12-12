package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.model.ItineraryStatus;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * When a trip moves by itself. Only forward, and only from Upcoming or Ongoing: a draft, a cancelled trip,
 * a completed trip or a trip without dates is left exactly as the owner set it.
 *
 * <p>"Today" is the trip's own calendar date. A Tokyo trip that starts on 12 November is already Ongoing
 * while it is still 11 November in UTC.
 */
final class TripStatusRules {

  private TripStatusRules() {
  }

  /**
   * @param timezone the trip's timezone id, such as Asia/Tokyo
   * @return the status the trip should have now, which is the current one when nothing changes
   * @throws DateTimeException when the timezone id is not a valid zone
   */
  static ItineraryStatus nextStatus(ItineraryStatus status, LocalDate start, LocalDate end, String timezone, Instant now) {
    if ((status != ItineraryStatus.UPCOMING && status != ItineraryStatus.ONGOING) || start == null || end == null) {
      return status;
    }
    LocalDate today = now.atZone(ZoneId.of(timezone)).toLocalDate();
    if (today.isAfter(end)) {
      // Also covers a trip nobody opened while it ran: Upcoming goes straight to Completed
      return ItineraryStatus.COMPLETED;
    }
    if (!today.isBefore(start)) {
      return ItineraryStatus.ONGOING;
    }
    return status;
  }
}
