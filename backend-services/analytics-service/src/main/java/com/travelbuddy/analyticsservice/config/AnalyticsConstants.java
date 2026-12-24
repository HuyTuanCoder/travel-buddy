package com.travelbuddy.analyticsservice.config;

/**
 * Shared Kafka topic names, HTTP/record headers, MDC keys, and event source literals used across
 * {@code analytics-service}. Kept outside {@link KafkaConfig} so producers, consumers, and HTTP
 * handlers do not depend on Spring wiring classes just to reference constants.
 */
public final class AnalyticsConstants {

  public static final String TRIP_EVENTS_TOPIC = "trip.events";
  public static final String EXPENSE_EVENTS_TOPIC = "expense.events";
  public static final String ACCOUNT_EVENTS_TOPIC = "account.events";
  public static final String UI_EVENTS_TOPIC = "ui.events";
  public static final String DLT_TOPIC = "analytics.events-dlt";

  public static final String USER_ID_HEADER = "X-User-Id";
  public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
  public static final String CORRELATION_ID_KEY = "correlationId";
  public static final String TRACEPARENT_HEADER = "traceparent";

  public static final String SOURCE_SERVER = "server";
  public static final String SOURCE_BROWSER = "browser";

  private AnalyticsConstants() {
  }
}
