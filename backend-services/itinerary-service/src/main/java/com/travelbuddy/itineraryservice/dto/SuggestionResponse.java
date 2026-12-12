package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.SuggestionKind;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * One suggestion as a given caller may see it. For the author, {@code content} is their current version and
 * {@code sentContent} the version others see (null if never sent). For everyone else, {@code content} is the
 * sent version and {@code sentContent} is omitted.
 */
public class SuggestionResponse {

  private UUID id;
  private UUID itineraryId;
  private String authorId;
  // The author's display name from user-service; null when it could not be reached
  private String authorName;
  private boolean mine;
  private SuggestionKind kind;
  private UUID targetId;
  private SuggestionStatus status;
  private JsonNode content;
  private JsonNode sentContent;
  private boolean hasUnsentChanges;
  private Instant createdAt;
  private Instant updatedAt;
  private Instant sentAt;
  private Instant resolvedAt;
  private String resolvedBy;

  public SuggestionResponse() {}

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }
  public UUID getItineraryId() { return itineraryId; }
  public void setItineraryId(UUID itineraryId) { this.itineraryId = itineraryId; }
  public String getAuthorId() { return authorId; }
  public void setAuthorId(String authorId) { this.authorId = authorId; }
  public String getAuthorName() { return authorName; }
  public void setAuthorName(String authorName) { this.authorName = authorName; }
  public boolean isMine() { return mine; }
  public void setMine(boolean mine) { this.mine = mine; }
  public SuggestionKind getKind() { return kind; }
  public void setKind(SuggestionKind kind) { this.kind = kind; }
  public UUID getTargetId() { return targetId; }
  public void setTargetId(UUID targetId) { this.targetId = targetId; }
  public SuggestionStatus getStatus() { return status; }
  public void setStatus(SuggestionStatus status) { this.status = status; }
  public JsonNode getContent() { return content; }
  public void setContent(JsonNode content) { this.content = content; }
  public JsonNode getSentContent() { return sentContent; }
  public void setSentContent(JsonNode sentContent) { this.sentContent = sentContent; }
  public boolean isHasUnsentChanges() { return hasUnsentChanges; }
  public void setHasUnsentChanges(boolean hasUnsentChanges) { this.hasUnsentChanges = hasUnsentChanges; }
  public Instant getCreatedAt() { return createdAt; }
  public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
  public Instant getSentAt() { return sentAt; }
  public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
  public Instant getResolvedAt() { return resolvedAt; }
  public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
  public String getResolvedBy() { return resolvedBy; }
  public void setResolvedBy(String resolvedBy) { this.resolvedBy = resolvedBy; }
}
