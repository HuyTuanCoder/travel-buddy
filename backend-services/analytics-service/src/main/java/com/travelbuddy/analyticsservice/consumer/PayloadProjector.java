package com.travelbuddy.analyticsservice.consumer;

import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Projects incoming server event payloads onto the allow-listed keys declared in the analytics
 * JSON Schema.
 *
 * <p>Domain topics ({@code trip.events}, {@code expense.events}) are owned by producer services
 * and may carry fat fields needed by {@code notification-service} (for example {@code tripTitle}
 * or {@code amountMinor}). Stripping undeclared keys here lets analytics accept valid producer
 * events without persisting free text or monetary amounts.
 */
public final class PayloadProjector {

  private PayloadProjector() {
  }

  /**
   * Returns a copy of {@code data} containing only keys present in {@code allowedKeys}.
   * Non-object inputs are returned unchanged so schema validation reports the type error.
   *
   * @param data        incoming event {@code data} node
   * @param allowedKeys exact property names declared by the event's analytics schema
   * @return allow-listed {@link ObjectNode}, or the original node if it is not an object
   */
  public static JsonNode allowList(JsonNode data, Set<String> allowedKeys) {
    if (data == null || !data.isObject()) {
      return data;
    }
    ObjectNode projected = JsonNodeFactory.instance.objectNode();
    for (String key : allowedKeys) {
      if (data.has(key)) {
        projected.set(key, data.get(key));
      }
    }
    return projected;
  }
}
