package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.MemberRole;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of the signed-in person's invitation inbox: which trip, who invited them (the trip's owner,
 * the only person who can invite) and the role they would get.
 */
public class PendingInvitationResponse {

  private UUID id;
  private UUID itineraryId;
  private String itineraryTitle;
  private MemberRole role;
  private Instant invitedAt;
  private String inviterId;
  // From user-service; null when it could not be reached
  private String inviterName;

  public PendingInvitationResponse() {}

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }
  public UUID getItineraryId() { return itineraryId; }
  public void setItineraryId(UUID itineraryId) { this.itineraryId = itineraryId; }
  public String getItineraryTitle() { return itineraryTitle; }
  public void setItineraryTitle(String itineraryTitle) { this.itineraryTitle = itineraryTitle; }
  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }
  public Instant getInvitedAt() { return invitedAt; }
  public void setInvitedAt(Instant invitedAt) { this.invitedAt = invitedAt; }
  public String getInviterId() { return inviterId; }
  public void setInviterId(String inviterId) { this.inviterId = inviterId; }
  public String getInviterName() { return inviterName; }
  public void setInviterName(String inviterName) { this.inviterName = inviterName; }
}
