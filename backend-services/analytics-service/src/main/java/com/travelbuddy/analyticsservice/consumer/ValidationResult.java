package com.travelbuddy.analyticsservice.consumer;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Result of validating an event envelope and its typed payload against {@code shared-events/}.
 *
 * @param valid         true when envelope, source, and payload satisfy their schemas
 * @param errors        human-readable validation failure reasons (empty when valid)
 * @param projectedData allow-listed payload safe to persist into {@code raw_*_events}
 */
public record ValidationResult(
    boolean valid,
    List<String> errors,
    JsonNode projectedData) {

  public static ValidationResult ok(JsonNode projectedData) {
    return new ValidationResult(true, List.of(), projectedData);
  }

  public static ValidationResult invalid(List<String> errors, JsonNode projectedData) {
    return new ValidationResult(false, List.copyOf(errors), projectedData);
  }
}
