package com.travelbuddy.expenseservice.access;

import java.util.UUID;

/**
 * Asks the trips service what a user may do on a trip. Implementations throw
 * {@link com.travelbuddy.expenseservice.exception.AccessDeniedException} for a non-member,
 * {@link com.travelbuddy.expenseservice.exception.NotFoundException} for a missing trip and
 * {@link com.travelbuddy.expenseservice.exception.ServiceUnavailableException} when the answer is unknown.
 */
public interface TripAccess {

  TripRole roleOf(UUID tripId, String userId);
}
