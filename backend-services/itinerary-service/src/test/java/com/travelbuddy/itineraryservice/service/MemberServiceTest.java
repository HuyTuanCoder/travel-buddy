package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.InvitationActionRequest;
import com.travelbuddy.itineraryservice.dto.InviteRequest;
import com.travelbuddy.itineraryservice.dto.UpdateMemberRoleRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryInvitation;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.repository.ItineraryInvitationRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryMemberRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link MemberService} covering invitations, role changes,
 * self-leave/kick rules, and atomic ownership transfer.
 */
@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

  @Mock private ItineraryRepository itineraryRepository;
  @Mock private ItineraryMemberRepository memberRepository;
  @Mock private ItineraryInvitationRepository invitationRepository;
  @Mock private AccessGuard accessGuard;
  @Mock private UserDirectory userDirectory;

  private MemberService memberService;
  private Itinerary itinerary;

  @BeforeEach
  void setUp() {
    memberService = new MemberService(
        itineraryRepository, memberRepository, invitationRepository, new ItineraryMapper(), accessGuard, userDirectory);
    itinerary = new Itinerary();
    itinerary.setId(UUID.randomUUID());
  }

  @Test
  void inviteMember_validatesSelfOwnerAndDuplicates() {
    InviteRequest selfInvite = new InviteRequest();
    selfInvite.setInviteeUserId("owner-1");
    selfInvite.setRole(MemberRole.EDITOR);
    assertThrows(InvalidRequestException.class,
        () -> memberService.inviteMember(itinerary.getId(), selfInvite, "owner-1"));

    InviteRequest ownerRole = new InviteRequest();
    ownerRole.setInviteeUserId("user-2");
    ownerRole.setRole(MemberRole.OWNER);
    assertThrows(InvalidRequestException.class,
        () -> memberService.inviteMember(itinerary.getId(), ownerRole, "owner-1"));

    InviteRequest valid = new InviteRequest();
    valid.setInviteeUserId("user-2");
    valid.setRole(MemberRole.EDITOR);

    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "user-2"))
        .thenReturn(Optional.of(new ItineraryMember()));
    assertThrows(ConflictException.class,
        () -> memberService.inviteMember(itinerary.getId(), valid, "owner-1"));

    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "user-2"))
        .thenReturn(Optional.empty());
    when(invitationRepository.findByItineraryIdAndUserId(itinerary.getId(), "user-2"))
        .thenReturn(Optional.of(new ItineraryInvitation()));
    assertThrows(ConflictException.class,
        () -> memberService.inviteMember(itinerary.getId(), valid, "owner-1"));

    when(invitationRepository.findByItineraryIdAndUserId(itinerary.getId(), "user-2"))
        .thenReturn(Optional.empty());
    when(itineraryRepository.findById(itinerary.getId())).thenReturn(Optional.of(itinerary));
    when(invitationRepository.save(any(ItineraryInvitation.class))).thenAnswer(inv -> {
      ItineraryInvitation i = inv.getArgument(0);
      i.setId(UUID.randomUUID());
      return i;
    });

    var inviteRes = memberService.inviteMember(itinerary.getId(), valid, "owner-1");
    assertEquals("user-2", inviteRes.getUserId());
    assertEquals(MemberRole.EDITOR, inviteRes.getRole());

    ArgumentCaptor<ItineraryInvitation> savedInvite = ArgumentCaptor.forClass(ItineraryInvitation.class);
    verify(invitationRepository).save(savedInvite.capture());
    assertEquals(MemberRole.EDITOR, savedInvite.getValue().getRole());
    verify(accessGuard, atLeastOnce()).verifyItineraryExists(itinerary.getId());
    verify(accessGuard, atLeastOnce()).verifyOwnership(itinerary.getId(), "owner-1");
  }

  @Test
  void respondToInvitation_handlesAcceptDeclineAndUnauthorized() {
    UUID invId = UUID.randomUUID();
    ItineraryInvitation invite = new ItineraryInvitation();
    invite.setId(invId);
    invite.setItinerary(itinerary);
    invite.setUserId("user-2");
    invite.setRole(MemberRole.VIEWER);

    when(invitationRepository.findById(invId)).thenReturn(Optional.of(invite));

    InvitationActionRequest accept = new InvitationActionRequest();
    accept.setAction("ACCEPTED");
    assertThrows(AccessDeniedException.class,
        () -> memberService.respondToInvitation(invId, accept, "wrong-user"));

    var acceptRes = memberService.respondToInvitation(invId, accept, "user-2");
    assertNotNull(acceptRes);
    ArgumentCaptor<ItineraryMember> savedMember = ArgumentCaptor.forClass(ItineraryMember.class);
    verify(memberRepository).save(savedMember.capture());
    assertEquals(itinerary, savedMember.getValue().getItinerary());
    assertEquals("user-2", savedMember.getValue().getUserId());
    assertEquals(MemberRole.VIEWER, savedMember.getValue().getRole());
    verify(invitationRepository).delete(invite);

    InvitationActionRequest decline = new InvitationActionRequest();
    decline.setAction("DECLINED");
    var declineRes = memberService.respondToInvitation(invId, decline, "user-2");
    assertNotNull(declineRes);

    InvitationActionRequest bad = new InvitationActionRequest();
    bad.setAction("MAYBE");
    assertThrows(InvalidRequestException.class,
        () -> memberService.respondToInvitation(invId, bad, "user-2"));

    UUID missingInvId = UUID.randomUUID();
    when(invitationRepository.findById(missingInvId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> memberService.respondToInvitation(missingInvId, accept, "user-2"));
  }

  @Test
  void removeUpdateRoleAndTransferOwnership_enforceOwnerInvariants() {
    ItineraryMember owner = new ItineraryMember();
    owner.setUserId("owner-1");
    owner.setRole(MemberRole.OWNER);
    ItineraryMember editor = new ItineraryMember();
    editor.setUserId("editor-1");
    editor.setRole(MemberRole.EDITOR);

    when(memberRepository.findByItineraryId(itinerary.getId())).thenReturn(List.of(owner, editor));
    when(invitationRepository.findByItineraryId(itinerary.getId())).thenReturn(List.of());
    assertEquals(2, memberService.getMembers(itinerary.getId(), "owner-1").getMembers().size());

    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "owner-1"))
        .thenReturn(Optional.of(owner));
    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "editor-1"))
        .thenReturn(Optional.of(editor));

    // Owner cannot leave or be kicked
    assertThrows(InvalidRequestException.class,
        () -> memberService.removeMemberOrRevokeInvite(itinerary.getId(), "owner-1", "owner-1"));
    assertThrows(InvalidRequestException.class,
        () -> memberService.removeMemberOrRevokeInvite(itinerary.getId(), "owner-1", "admin-2"));

    // Transfer ownership demotes current owner to EDITOR and promotes editor to OWNER
    when(memberRepository.save(any(ItineraryMember.class))).thenAnswer(inv -> inv.getArgument(0));
    var transferred = memberService.transferOwnership(itinerary.getId(), "editor-1", "owner-1");
    assertNotNull(transferred);
    assertEquals(MemberRole.EDITOR, owner.getRole());
    assertEquals(MemberRole.OWNER, editor.getRole());

    UpdateMemberRoleRequest roleReq = new UpdateMemberRoleRequest();
    roleReq.setRole(MemberRole.VIEWER);
    assertEquals(MemberRole.VIEWER,
        memberService.updateMemberRole(itinerary.getId(), "editor-1", roleReq, "owner-1").getRole());
    assertThrows(InvalidRequestException.class,
        () -> memberService.updateMemberRole(itinerary.getId(), "owner-1", roleReq, "owner-1"));
    roleReq.setRole(MemberRole.OWNER);
    assertThrows(InvalidRequestException.class,
        () -> memberService.updateMemberRole(itinerary.getId(), "editor-1", roleReq, "owner-1"));

    assertThrows(InvalidRequestException.class,
        () -> memberService.transferOwnership(itinerary.getId(), "owner-1", "owner-1"));

    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "unknown-member"))
        .thenReturn(Optional.empty());
    roleReq.setRole(MemberRole.VIEWER);
    assertThrows(ItineraryNotFoundException.class,
        () -> memberService.updateMemberRole(itinerary.getId(), "unknown-member", roleReq, "owner-1"));
    assertThrows(AccessDeniedException.class,
        () -> memberService.transferOwnership(itinerary.getId(), "editor-1", "unknown-member"));
    assertThrows(ItineraryNotFoundException.class,
        () -> memberService.transferOwnership(itinerary.getId(), "unknown-member", "owner-1"));

    // Non-owner editor can self-leave
    editor.setRole(MemberRole.EDITOR);
    memberService.removeMemberOrRevokeInvite(itinerary.getId(), "editor-1", "editor-1");
    verify(memberRepository).delete(editor);

    // Owner can revoke pending invitation
    ItineraryInvitation pending = new ItineraryInvitation();
    pending.setUserId("invited-1");
    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "invited-1"))
        .thenReturn(Optional.empty());
    when(invitationRepository.findByItineraryIdAndUserId(itinerary.getId(), "invited-1"))
        .thenReturn(Optional.of(pending));
    memberService.removeMemberOrRevokeInvite(itinerary.getId(), "invited-1", "owner-1");
    verify(invitationRepository).delete(pending);

    when(memberRepository.findByItineraryIdAndUserId(itinerary.getId(), "missing"))
        .thenReturn(Optional.empty());
    when(invitationRepository.findByItineraryIdAndUserId(itinerary.getId(), "missing"))
        .thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> memberService.removeMemberOrRevokeInvite(itinerary.getId(), "missing", "owner-1"));

    verify(accessGuard, atLeastOnce()).verifyItineraryExists(itinerary.getId());
    verify(accessGuard, atLeastOnce()).verifyOwnership(itinerary.getId(), "owner-1");
  }
}
