package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.MemberRole;

import java.time.Instant;
import java.util.UUID;

/**
 * Response shape for pending invitations — used in POST invite response and GET members list.
 */
public class InvitationResponse {

  private UUID id;
  private UUID itineraryId;
  private String userId;
  private MemberRole role;
  private Instant invitedAt;
  // The invited person's name and email, from user-service; null when it could not be reached
  private String displayName;
  private String email;

  public InvitationResponse() {}

  public String getDisplayName() { return displayName; }
  public void setDisplayName(String displayName) { this.displayName = displayName; }

  public String getEmail() { return email; }
  public void setEmail(String email) { this.email = email; }

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }

  public UUID getItineraryId() { return itineraryId; }
  public void setItineraryId(UUID itineraryId) { this.itineraryId = itineraryId; }

  public String getUserId() { return userId; }
  public void setUserId(String userId) { this.userId = userId; }

  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }

  public Instant getInvitedAt() { return invitedAt; }
  public void setInvitedAt(Instant invitedAt) { this.invitedAt = invitedAt; }

  @Override
  public String toString() {
    return "InvitationResponse{id=" + id + ", userId='" + userId + "', role=" + role + "}";
  }
}
