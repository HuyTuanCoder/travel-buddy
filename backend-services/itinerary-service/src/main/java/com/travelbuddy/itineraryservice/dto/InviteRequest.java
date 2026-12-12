package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.MemberRole;
import jakarta.validation.constraints.NotNull;

public class InviteRequest {

  // Exactly one of inviteeUserId and inviteeEmail must be given; the service checks it
  private String inviteeUserId;

  private String inviteeEmail;

  @NotNull(message = "Role is required")
  private MemberRole role;

  public InviteRequest() {}

  public InviteRequest(String inviteeUserId, MemberRole role) {
    this.inviteeUserId = inviteeUserId;
    this.role = role;
  }

  public String getInviteeEmail() { return inviteeEmail; }
  public void setInviteeEmail(String inviteeEmail) { this.inviteeEmail = inviteeEmail; }

  public String getInviteeUserId() { return inviteeUserId; }
  public void setInviteeUserId(String inviteeUserId) { this.inviteeUserId = inviteeUserId; }

  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }

  @Override
  public String toString() {
    return "InviteRequest{inviteeUserId='" + inviteeUserId + "', inviteeEmail='" + inviteeEmail + "', role=" + role + "}";
  }
}
