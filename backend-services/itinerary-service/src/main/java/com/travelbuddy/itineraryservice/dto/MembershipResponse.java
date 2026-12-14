package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.MemberRole;

/** Answer of GET /itineraries/{id}/membership: only the caller's role, nothing else about the trip. */
public class MembershipResponse {

  private MemberRole role;

  public MembershipResponse() {}

  public MembershipResponse(MemberRole role) { this.role = role; }

  public MemberRole getRole() { return role; }
  public void setRole(MemberRole role) { this.role = role; }
}
