package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.model.MemberRole;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Response shape for GET /itineraries/{id} — the full trip planner view.
 * Nests members, days, and stops so the frontend can render everything in one call.
 */
public class ItineraryDetailResponse {

  private UUID id;
  private String ownerId;
  private String title;
  private ItineraryStatus status;
  private String timezone;
  private String destinationName;
  private String destinationPlaceId;
  private LocalDate startDate;
  private LocalDate endDate;
  private CollaborationMode collaborationMode;
  // The caller's own role on this trip, so the UI can grey out what they cannot do
  private MemberRole role;
  // True when the caller has hidden this trip from their own list
  private boolean archived;
  private Instant createdAt;
  private Instant updatedAt;
  private List<ItineraryMemberResponse> members;
  private List<ItineraryDayResponse> days;

  public ItineraryDetailResponse() {}

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }

  public String getOwnerId() { return ownerId; }
  public void setOwnerId(String ownerId) { this.ownerId = ownerId; }

  public String getTitle() { return title; }
  public void setTitle(String title) { this.title = title; }

  public ItineraryStatus getStatus() { return status; }
  public void setStatus(ItineraryStatus status) { this.status = status; }

  public CollaborationMode getCollaborationMode() { return collaborationMode; }
  public void setCollaborationMode(CollaborationMode collaborationMode) { this.collaborationMode = collaborationMode; }
  public boolean isArchived() { return archived; }
  public void setArchived(boolean archived) { this.archived = archived; }

  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }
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

  public Instant getCreatedAt() { return createdAt; }
  public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

  public Instant getUpdatedAt() { return updatedAt; }
  public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

  public List<ItineraryMemberResponse> getMembers() { return members; }
  public void setMembers(List<ItineraryMemberResponse> members) { this.members = members; }

  public List<ItineraryDayResponse> getDays() { return days; }
  public void setDays(List<ItineraryDayResponse> days) { this.days = days; }

  @Override
  public String toString() {
    return "ItineraryDetailResponse{id=" + id + ", title='" + title + "', members=" +
        (members != null ? members.size() : 0) + ", days=" + (days != null ? days.size() : 0) + "}";
  }
}
