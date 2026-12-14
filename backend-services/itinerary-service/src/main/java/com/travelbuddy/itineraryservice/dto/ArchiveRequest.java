package com.travelbuddy.itineraryservice.dto;

import jakarta.validation.constraints.NotNull;

/** Body of PUT /itineraries/{id}/archive: hide the trip from the caller's list, or bring it back. */
public class ArchiveRequest {

  @NotNull(message = "archived is required")
  private Boolean archived;

  public ArchiveRequest() {}

  public Boolean getArchived() { return archived; }
  public void setArchived(Boolean archived) { this.archived = archived; }
}
