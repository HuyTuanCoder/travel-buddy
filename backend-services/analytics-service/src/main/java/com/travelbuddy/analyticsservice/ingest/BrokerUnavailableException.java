package com.travelbuddy.analyticsservice.ingest;

/**
 * Thrown when Kafka refuses or times out confirming a browser event publish so
 * {@link ActivityController} answers {@code 503 Service Unavailable} instead of a fake {@code 202}.
 */
public class BrokerUnavailableException extends RuntimeException {

  public BrokerUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
