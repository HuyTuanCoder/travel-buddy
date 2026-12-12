package com.travelbuddy.itineraryservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public class CreateItineraryRequest {

  @NotBlank(message = "Title is required")
  @Size(max = 255, message = "Title must be 255 characters or less")
  private String title;

  @NotBlank(message = "Timezone is required")
  private String timezone;

  // Optional. Dates come as a pair: both or neither (the service checks the range).
  @Size(max = 255, message = "Destination must be 255 characters or less")
  private String destinationName;

  @Size(max = 255, message = "Destination place id must be 255 characters or less")
  private String destinationPlaceId;

  private LocalDate startDate;

  private LocalDate endDate;

  public CreateItineraryRequest() {
  }

  public CreateItineraryRequest(String title, String timezone) {
    this.title = title;
    this.timezone = timezone;
  }

  public String getTitle() {
    return title;
  }

  public void setTitle(String title) {
    this.title = title;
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

  @Override
  public String toString() {
    return "CreateItineraryRequest{title='" + title + "', timezone='" + timezone + "', destination='" + destinationName
        + "', startDate=" + startDate + ", endDate=" + endDate + "}";
  }
}
