package com.travelbuddy.analyticsservice.consumer;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Null-safe typed accessors for Jackson 3 {@link JsonNode} objects shared across ingestion,
 * envelope validation, and fact projection.
 */
public final class JsonFieldReaders {

  private JsonFieldReaders() {
  }

  /** Returns the field's string value when present and textual, otherwise {@code null}. */
  public static String textOrNull(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    return (value != null && value.isString()) ? value.asString() : null;
  }

  /** Returns the field's string value when present and textual, otherwise {@code fallback}. */
  public static String textOrDefault(JsonNode node, String field, String fallback) {
    String value = textOrNull(node, field);
    return value != null ? value : fallback;
  }

  /** Parses the field as a {@link UUID}, or returns {@code null} if missing or non-string. */
  public static UUID uuidOrNull(JsonNode node, String field) {
    String text = textOrNull(node, field);
    return text == null ? null : UUID.fromString(text);
  }

  /** Parses the field as an {@link Instant}, or returns {@code null} if missing or non-string. */
  public static Instant instantOrNull(JsonNode node, String field) {
    String text = textOrNull(node, field);
    return text == null ? null : Instant.parse(text);
  }
}
