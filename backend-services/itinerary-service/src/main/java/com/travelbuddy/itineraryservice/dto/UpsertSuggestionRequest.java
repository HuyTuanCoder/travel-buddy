package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.SuggestionKind;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * Body of POST /itineraries/{id}/suggestions. Creates a suggestion, or updates the caller's existing live one:
 * pass {@code id} to update a specific suggestion (needed for NEW_STOP and NEW_DAY), otherwise the caller's live
 * suggestion for the same kind and {@code targetId} is updated if there is one.
 * {@code content}'s shape depends on {@code kind}, see {@link SuggestionKind}.
 */
public class UpsertSuggestionRequest {

  private UUID id;

  @NotNull(message = "kind is required")
  private SuggestionKind kind;

  private UUID targetId;

  @NotNull(message = "content is required")
  private JsonNode content;

  public UpsertSuggestionRequest() {}

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }
  public SuggestionKind getKind() { return kind; }
  public void setKind(SuggestionKind kind) { this.kind = kind; }
  public UUID getTargetId() { return targetId; }
  public void setTargetId(UUID targetId) { this.targetId = targetId; }
  public JsonNode getContent() { return content; }
  public void setContent(JsonNode content) { this.content = content; }
}
