package com.travelbuddy.itineraryservice.exception;

import java.util.List;

/**
 * Shortening a trip would remove days that still have stops. The caller repeats the request with
 * confirmRemoveDays=true once the person has agreed.
 */
public class DaysHaveStopsException extends RuntimeException {

  private final List<Integer> dayNumbers;

  public DaysHaveStopsException(List<Integer> dayNumbers) {
    super("Shortening this trip removes days that have stops: "
        + dayNumbers.stream().map(n -> "Day " + n).toList());
    this.dayNumbers = dayNumbers;
  }

  /** The numbers of the days that have stops, in order. */
  public List<Integer> getDayNumbers() {
    return dayNumbers;
  }
}
