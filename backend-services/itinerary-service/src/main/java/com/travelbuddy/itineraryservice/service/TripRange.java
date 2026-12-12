package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.exception.InvalidRequestException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * The rules for a trip's date range, kept apart from the database code so they can be read and tested alone.
 * A range is two calendar dates, both included: 12 to 16 November is five days.
 */
final class TripRange {

  /** The longest trip the app plans; keeps generated days sensible. */
  static final int MAX_DAYS = 60;

  private TripRange() {
  }

  /**
   * Checks a start and end date and returns how many days they cover.
   *
   * @return the number of days, or 0 when both are null (a trip without dates)
   * @throws InvalidRequestException when only one is given, the end is before the start, or the range is
   *                                 longer than {@link #MAX_DAYS}
   */
  static int validatedDayCount(LocalDate start, LocalDate end) {
    if (start == null && end == null) {
      return 0;
    }
    if (start == null || end == null) {
      throw new InvalidRequestException("Give both a start date and an end date, or neither");
    }
    if (end.isBefore(start)) {
      throw new InvalidRequestException("The end date cannot be before the start date");
    }
    long days = ChronoUnit.DAYS.between(start, end) + 1;
    if (days > MAX_DAYS) {
      throw new InvalidRequestException("A trip can be at most " + MAX_DAYS + " days long");
    }
    return (int) days;
  }
}
