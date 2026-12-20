package com.travelbuddy.itineraryservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelbuddy.itineraryservice.dto.InvitationResponse;
import com.travelbuddy.itineraryservice.dto.ItineraryMemberResponse;
import com.travelbuddy.itineraryservice.dto.MemberListResponse;
import com.travelbuddy.itineraryservice.dto.PendingInvitationResponse;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.GlobalExceptionHandler;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.ServiceUnavailableException;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.service.MemberService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Member and invitation endpoints over HTTP, with the service mocked. */
@WebMvcTest(MemberController.class)
@Import(GlobalExceptionHandler.class)
class MemberControllerTest {

  private static final UUID TRIP = UUID.randomUUID();
  private static final UUID INVITATION = UUID.randomUUID();
  private static final String USER = "owner";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private MemberService service;

  private static ItineraryMemberResponse member(String userId, MemberRole role) {
    ItineraryMemberResponse response = new ItineraryMemberResponse();
    response.setUserId(userId);
    response.setRole(role);
    return response;
  }

  @Test
  void listsTheCallersPendingInvitations() throws Exception {
    PendingInvitationResponse invite = new PendingInvitationResponse();
    invite.setId(INVITATION);
    invite.setRole(MemberRole.EDITOR);
    when(service.listPendingInvitations("bob")).thenReturn(List.of(invite));

    mockMvc.perform(get("/itineraries/invitations/pending").header("X-User-Id", "bob"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(INVITATION.toString()))
        .andExpect(jsonPath("$[0].role").value("EDITOR"));
  }

  @Test
  void listsMembersAndPendingInvites() throws Exception {
    when(service.getMembers(TRIP, USER)).thenReturn(
        new MemberListResponse(List.of(member(USER, MemberRole.OWNER)), List.of(new InvitationResponse())));

    mockMvc.perform(get("/itineraries/{id}/members", TRIP).header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.members[0].role").value("OWNER"))
        .andExpect(jsonPath("$.pendingInvitations.length()").value(1));
  }

  @Test
  void invitesAndAnswers201() throws Exception {
    when(service.inviteMember(eq(TRIP), any(), eq(USER))).thenReturn(new InvitationResponse());

    mockMvc.perform(post("/itineraries/{id}/invitations", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"inviteeEmail\":\"bob@example.com\",\"role\":\"EDITOR\"}"))
        .andExpect(status().isCreated());

    verify(service).inviteMember(eq(TRIP),
        argThat(r -> "bob@example.com".equals(r.getInviteeEmail()) && r.getRole() == MemberRole.EDITOR), eq(USER));
  }

  @Test
  void anInviteNeedsARole() throws Exception {
    mockMvc.perform(post("/itineraries/{id}/invitations", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"inviteeEmail\":\"bob@example.com\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.role").value("Role is required"));
    verifyNoInteractions(service);
  }

  @Test
  void inviteErrorsMapToStatusCodes() throws Exception {
    when(service.inviteMember(eq(TRIP), argThat(r -> "me@example.com".equals(r.getInviteeEmail())), eq(USER)))
        .thenThrow(new InvalidRequestException("You cannot invite yourself"));
    when(service.inviteMember(eq(TRIP), argThat(r -> "bob@example.com".equals(r.getInviteeEmail())), eq(USER)))
        .thenThrow(new ConflictException("Already invited"));
    when(service.inviteMember(eq(TRIP), argThat(r -> "cat@example.com".equals(r.getInviteeEmail())), eq(USER)))
        .thenThrow(new ServiceUnavailableException("User directory is not reachable"));

    String body = "{\"inviteeEmail\":\"%s\",\"role\":\"EDITOR\"}";
    mockMvc.perform(post("/itineraries/{id}/invitations", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content(body.formatted("me@example.com")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("You cannot invite yourself"));
    mockMvc.perform(post("/itineraries/{id}/invitations", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content(body.formatted("bob@example.com")))
        .andExpect(status().isConflict());
    mockMvc.perform(post("/itineraries/{id}/invitations", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content(body.formatted("cat@example.com")))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void respondsToAnInvitation() throws Exception {
    when(service.respondToInvitation(eq(INVITATION), any(), eq("bob"))).thenReturn(member("bob", MemberRole.EDITOR));

    mockMvc.perform(put("/itineraries/invitations/{id}/respond", INVITATION).header("X-User-Id", "bob")
            .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"ACCEPT\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value("bob"));

    mockMvc.perform(put("/itineraries/invitations/{id}/respond", INVITATION).header("X-User-Id", "bob")
            .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\" \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.action").value("Action is required"));
  }

  @Test
  void removesAMember() throws Exception {
    mockMvc.perform(delete("/itineraries/{id}/members/{target}", TRIP, "bob").header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(service).removeMemberOrRevokeInvite(TRIP, "bob", USER);
  }

  @Test
  void changesARoleAndRequiresOne() throws Exception {
    when(service.updateMemberRole(eq(TRIP), eq("bob"), any(), eq(USER))).thenReturn(member("bob", MemberRole.VIEWER));

    mockMvc.perform(put("/itineraries/{id}/members/{target}/role", TRIP, "bob").header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("VIEWER"));
    mockMvc.perform(put("/itineraries/{id}/members/{target}/role", TRIP, "bob").header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void transfersOwnership() throws Exception {
    when(service.transferOwnership(TRIP, "bob", USER)).thenReturn(member("bob", MemberRole.OWNER));

    mockMvc.perform(put("/itineraries/{id}/members/{target}/transfer-ownership", TRIP, "bob").header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("OWNER"));
  }
}
