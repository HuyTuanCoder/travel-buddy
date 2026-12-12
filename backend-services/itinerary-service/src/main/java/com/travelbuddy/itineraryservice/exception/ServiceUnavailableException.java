package com.travelbuddy.itineraryservice.exception;

/** A service this one depends on is not answering; the request can be retried later. */
public class ServiceUnavailableException extends RuntimeException {
  public ServiceUnavailableException(String message) {
    super(message);
  }
}
