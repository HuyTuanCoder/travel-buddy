package com.travelbuddy.analyticsservice.ingest;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Request body accepted by {@code POST /activity}.
 *
 * @param events                batch of 1 to 50 browser activity event envelopes
 * @param droppedSinceLastBatch count of events dropped from the client queue when capped at 500
 */
public record ActivityBatchRequest(
    List<JsonNode> events,
    Integer droppedSinceLastBatch) {
}
