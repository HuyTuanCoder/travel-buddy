package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.model.MemberRole;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response shape for GET /itineraries — the trip card in the list view.
 * Includes the current user's role so the frontend knows what UI controls to show.
 */
public class ItinerarySummaryResponse {

  private UUID id;
  private String title;
  private ItineraryStatus status;
  private String timezone;
  private String destinationName;
  private String destinationPlaceId;
  private LocalDate startDate;
  private LocalDate endDate;
  private CollaborationMode collaborationMode;
  private MemberRole role;
  // True when the caller has hidden this trip from their own list
  private boolean archived;
  private Instant createdAt;

  public ItinerarySummaryResponse() {}

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }

  public String getTitle() { return title; }
  public void setTitle(String title) { this.title = title; }

  public ItineraryStatus getStatus() { return status; }
  public void setStatus(ItineraryStatus status) { this.status = status; }

  public CollaborationMode getCollaborationMode() { return collaborationMode; }
  public void setCollaborationMode(CollaborationMode collaborationMode) { this.collaborationMode = collaborationMode; }
  public String getDestinationName() { return destinationName; }
  public void setDestinationName(String destinationName) { this.destinationName = destinationName; }
  public String getDestinationPlaceId() { return destinationPlaceId; }
  public void setDestinationPlaceId(String destinationPlaceId) { this.destinationPlaceId = destinationPlaceId; }
  public LocalDate getStartDate() { return startDate; }
  public void setStartDate(LocalDate startDate) { this.startDate = startDate; }
  public LocalDate getEndDate() { return endDate; }
  public void setEndDate(LocalDate endDate) { this.endDate = endDate; }
  public String getTimezone() { return timezone; }
  public void setTimezone(String timezone) { this.timezone = timezone; }

  public boolean isArchived() { return archived; }
  public void setArchived(boolean archived) { this.archived = archived; }

  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }

  public Instant getCreatedAt() { return createdAt; }
  public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

  @Override
  public String toString() {
    return "ItinerarySummaryResponse{id=" + id + ", title='" + title + "', role=" + role + "}";
  }
}
