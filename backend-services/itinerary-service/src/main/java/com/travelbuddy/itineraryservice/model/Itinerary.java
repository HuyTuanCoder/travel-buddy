package com.travelbuddy.itineraryservice.model;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "itinerary")
public class Itinerary {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "owner_id", nullable = false, updatable = false)
  private String ownerId;

  @Column(nullable = false)
  private String title;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private ItineraryStatus status = ItineraryStatus.DRAFT;

  @Column(nullable = false)
  private String timezone;

  // Where the trip goes and when. All four are null for a trip without dates.
  // The dates are calendar dates read in this trip's own timezone, never instants.
  @Column(name = "destination_name")
  private String destinationName;

  @Column(name = "destination_place_id")
  private String destinationPlaceId;

  @Column(name = "start_date")
  private LocalDate startDate;

  @Column(name = "end_date")
  private LocalDate endDate;

  // columnDefinition gives rows that already exist the OPEN default when the column is added
  @Enumerated(EnumType.STRING)
  @Column(name = "collaboration_mode", nullable = false, columnDefinition = "varchar(16) default 'OPEN'")
  private CollaborationMode collaborationMode = CollaborationMode.OPEN;

  // Per-trip monotonic sequence counter stamped on outbox events inside the business transaction.
  @Column(name = "event_seq", nullable = false, columnDefinition = "bigint default 0")
  private long eventSeq = 0L;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @PrePersist
  protected void onCreate() {
    createdAt = Instant.now();
    updatedAt = Instant.now();
  }

  @PreUpdate
  protected void onUpdate() {
    updatedAt = Instant.now();
  }

  // --- Getters and Setters ---

  public UUID getId() {
    return id;
  }

  public void setId(UUID id) {
    this.id = id;
  }

  public String getOwnerId() {
    return ownerId;
  }

  public void setOwnerId(String ownerId) {
    this.ownerId = ownerId;
  }

  public String getTitle() {
    return title;
  }

  public void setTitle(String title) {
    this.title = title;
  }

  public ItineraryStatus getStatus() {
    return status;
  }

  public void setStatus(ItineraryStatus status) {
    this.status = status;
  }

  public String getTimezone() {
    return timezone;
  }

  public void setTimezone(String timezone) {
    this.timezone = timezone;
  }

  public String getDestinationName() { return destinationName; }
  public void setDestinationName(String destinationName) { this.destinationName = destinationName; }

  public String getDestinationPlaceId() { return destinationPlaceId; }
  public void setDestinationPlaceId(String destinationPlaceId) { this.destinationPlaceId = destinationPlaceId; }

  public LocalDate getStartDate() { return startDate; }
  public void setStartDate(LocalDate startDate) { this.startDate = startDate; }

  public LocalDate getEndDate() { return endDate; }
  public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

  public CollaborationMode getCollaborationMode() {
    return collaborationMode;
  }

  public void setCollaborationMode(CollaborationMode collaborationMode) {
    this.collaborationMode = collaborationMode;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
  }

  public long getEventSeq() {
    return eventSeq;
  }

  public void setEventSeq(long eventSeq) {
    this.eventSeq = eventSeq;
  }
}
