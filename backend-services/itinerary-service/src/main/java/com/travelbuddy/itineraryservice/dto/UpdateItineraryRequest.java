package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public class UpdateItineraryRequest {

  // All fields optional — only non-null values get applied
  @Size(min = 1, max = 255, message = "Title must be between 1 and 255 characters")
  private String title;

  private String timezone;

  private ItineraryStatus status;

  // Owner only. Moving the dates re-dates the days; give both or neither.
  private LocalDate startDate;
  private LocalDate endDate;
  // Shortening a trip removes its last days; days that have stops are only removed when this is true
  private Boolean confirmRemoveDays;
  private String destinationName;
  private String destinationPlaceId;
  // Owner only: who may change the itinerary directly
  private CollaborationMode collaborationMode;

  public UpdateItineraryRequest() {}

  public String getTitle() { return title; }
  public void setTitle(String title) { this.title = title; }

  public String getTimezone() { return timezone; }
  public void setTimezone(String timezone) { this.timezone = timezone; }

  public CollaborationMode getCollaborationMode() { return collaborationMode; }
  public void setCollaborationMode(CollaborationMode collaborationMode) { this.collaborationMode = collaborationMode; }

  public LocalDate getStartDate() { return startDate; }
  public void setStartDate(LocalDate startDate) { this.startDate = startDate; }

  public LocalDate getEndDate() { return endDate; }
  public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

  public Boolean getConfirmRemoveDays() { return confirmRemoveDays; }
  public void setConfirmRemoveDays(Boolean confirmRemoveDays) { this.confirmRemoveDays = confirmRemoveDays; }

  public String getDestinationName() { return destinationName; }
  public void setDestinationName(String destinationName) { this.destinationName = destinationName; }

  public String getDestinationPlaceId() { return destinationPlaceId; }
  public void setDestinationPlaceId(String destinationPlaceId) { this.destinationPlaceId = destinationPlaceId; }

  public ItineraryStatus getStatus() { return status; }
  public void setStatus(ItineraryStatus status) { this.status = status; }

  @Override
  public String toString() {
    return "UpdateItineraryRequest{title='" + title + "', timezone='" + timezone + "', status=" + status + ", collaborationMode=" + collaborationMode + "}";
  }
}
