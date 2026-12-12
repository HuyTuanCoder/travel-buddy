package com.travelbuddy.itineraryservice.model;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One person's proposed change to one stop or day of a trip. See {@link SuggestionKind} for the content shapes.
 * <p>
 * {@code content} is the author's current version. {@code sentContent} is the version everyone else sees; it is
 * null while the suggestion was never sent. When the author edits a sent suggestion, {@code content} moves ahead of
 * {@code sentContent} until they send again. {@code base} records what the targeted values were when the content
 * was written, so a later change to them can mark the suggestion OUTDATED.
 */
@Entity
@Table(name = "suggestion", indexes = {
    @Index(name = "idx_suggestion_trip_author", columnList = "itinerary_id, author_id")
})
public class Suggestion {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "itinerary_id", nullable = false, updatable = false)
  private UUID itineraryId;

  @Column(name = "author_id", nullable = false, updatable = false)
  private String authorId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false)
  private SuggestionKind kind;

  // The stop or day this is about; null for NEW_DAY
  @Column(name = "target_id", updatable = false)
  private UUID targetId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private SuggestionStatus status = SuggestionStatus.UNSENT;

  @Column(nullable = false, columnDefinition = "TEXT")
  private String content;

  @Column(name = "sent_content", columnDefinition = "TEXT")
  private String sentContent;

  @Column(nullable = false, columnDefinition = "TEXT")
  private String base;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "sent_at")
  private Instant sentAt;

  @Column(name = "resolved_at")
  private Instant resolvedAt;

  @Column(name = "resolved_by")
  private String resolvedBy;

  @PrePersist
  protected void onCreate() {
    createdAt = Instant.now();
    updatedAt = Instant.now();
  }

  @PreUpdate
  protected void onUpdate() {
    updatedAt = Instant.now();
  }

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }
  public UUID getItineraryId() { return itineraryId; }
  public void setItineraryId(UUID itineraryId) { this.itineraryId = itineraryId; }
  public String getAuthorId() { return authorId; }
  public void setAuthorId(String authorId) { this.authorId = authorId; }
  public SuggestionKind getKind() { return kind; }
  public void setKind(SuggestionKind kind) { this.kind = kind; }
  public UUID getTargetId() { return targetId; }
  public void setTargetId(UUID targetId) { this.targetId = targetId; }
  public SuggestionStatus getStatus() { return status; }
  public void setStatus(SuggestionStatus status) { this.status = status; }
  public String getContent() { return content; }
  public void setContent(String content) { this.content = content; }
  public String getSentContent() { return sentContent; }
  public void setSentContent(String sentContent) { this.sentContent = sentContent; }
  public String getBase() { return base; }
  public void setBase(String base) { this.base = base; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  public Instant getSentAt() { return sentAt; }
  public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
  public Instant getResolvedAt() { return resolvedAt; }
  public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
  public String getResolvedBy() { return resolvedBy; }
  public void setResolvedBy(String resolvedBy) { this.resolvedBy = resolvedBy; }
}
