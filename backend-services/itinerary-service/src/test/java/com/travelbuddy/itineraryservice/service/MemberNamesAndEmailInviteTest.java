package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.directory.UserDirectoryUnavailableException;
import com.travelbuddy.itineraryservice.dto.InviteRequest;
import com.travelbuddy.itineraryservice.dto.MemberListResponse;
import com.travelbuddy.itineraryservice.dto.PendingInvitationResponse;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.exception.ServiceUnavailableException;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryInvitation;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.repository.ItineraryInvitationRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryMemberRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Inviting by email, the invitation inbox, and putting names on members and invitees. */
@ExtendWith(MockitoExtension.class)
class MemberNamesAndEmailInviteTest {

  @Mock private ItineraryRepository itineraryRepository;
  @Mock private ItineraryMemberRepository memberRepository;
  @Mock private ItineraryInvitationRepository invitationRepository;
  @Mock private AccessGuard accessGuard;
  @Mock private UserDirectory userDirectory;

  private MemberService memberService;
  private Itinerary trip;

  @BeforeEach
  void setUp() {
    memberService = new MemberService(
        itineraryRepository, memberRepository, invitationRepository, new ItineraryMapper(), accessGuard, userDirectory);
    trip = new Itinerary();
    trip.setId(UUID.randomUUID());
    trip.setOwnerId("owner-1");
    trip.setTitle("Tokyo");
  }

  private InviteRequest emailInvite(String email) {
    InviteRequest request = new InviteRequest();
    request.setInviteeEmail(email);
    request.setRole(MemberRole.EDITOR);
    return request;
  }

  @Test
  void anEmailIsResolvedToTheAccountsIdAndTheInvitationIsStoredForThatId() {
    when(userDirectory.findByEmail("alex@example.com"))
        .thenReturn(Optional.of(new UserDirectory.Person("user-9", "Alex", "alex@example.com")));
    when(memberRepository.findByItineraryIdAndUserId(trip.getId(), "user-9")).thenReturn(Optional.empty());
    when(invitationRepository.findByItineraryIdAndUserId(trip.getId(), "user-9")).thenReturn(Optional.empty());
    when(itineraryRepository.findById(trip.getId())).thenReturn(Optional.of(trip));
    when(invitationRepository.save(any(ItineraryInvitation.class))).thenAnswer(i -> i.getArgument(0));

    var response = memberService.inviteMember(trip.getId(), emailInvite("alex@example.com"), "owner-1");

    assertEquals("user-9", response.getUserId());
    ArgumentCaptor<ItineraryInvitation> saved = ArgumentCaptor.forClass(ItineraryInvitation.class);
    verify(invitationRepository).save(saved.capture());
    assertEquals("user-9", saved.getValue().getUserId());
  }

  @Test
  void anUnknownEmailIsNotFoundWithAClearMessageAndNothingIsSaved() {
    when(userDirectory.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

    ItineraryNotFoundException e = assertThrows(ItineraryNotFoundException.class,
        () -> memberService.inviteMember(trip.getId(), emailInvite("nobody@example.com"), "owner-1"));

    assertEquals("No Travel Buddy account uses that email", e.getMessage());
    verify(invitationRepository, never()).save(any());
  }

  @Test
  void aDirectoryOutageBecomesAServiceUnavailableAnswer() {
    when(userDirectory.findByEmail("alex@example.com"))
        .thenThrow(new UserDirectoryUnavailableException("down", new RuntimeException()));

    assertThrows(ServiceUnavailableException.class,
        () -> memberService.inviteMember(trip.getId(), emailInvite("alex@example.com"), "owner-1"));
  }

  @Test
  void exactlyOneOfEmailAndUserIdMustBeGiven() {
    InviteRequest neither = new InviteRequest();
    neither.setRole(MemberRole.VIEWER);
    assertThrows(InvalidRequestException.class, () -> memberService.inviteMember(trip.getId(), neither, "owner-1"));

    InviteRequest both = emailInvite("alex@example.com");
    both.setInviteeUserId("user-9");
    assertThrows(InvalidRequestException.class, () -> memberService.inviteMember(trip.getId(), both, "owner-1"));
  }

  @Test
  void invitingYourOwnEmailIsRefused() {
    when(userDirectory.findByEmail("me@example.com"))
        .thenReturn(Optional.of(new UserDirectory.Person("owner-1", "Me", "me@example.com")));

    assertThrows(InvalidRequestException.class,
        () -> memberService.inviteMember(trip.getId(), emailInvite("me@example.com"), "owner-1"));
  }

  @Test
  void membersAndInviteesGetTheirNamesFromOneBatchCall() {
    ItineraryMember owner = member("owner-1", MemberRole.OWNER);
    ItineraryMember editor = member("user-2", MemberRole.EDITOR);
    ItineraryInvitation invite = invitation("user-3", MemberRole.VIEWER);
    when(memberRepository.findByItineraryId(trip.getId())).thenReturn(List.of(owner, editor));
    when(invitationRepository.findByItineraryId(trip.getId())).thenReturn(List.of(invite));
    when(userDirectory.peopleById(anyCollection())).thenReturn(Map.of(
        "owner-1", new UserDirectory.Person("owner-1", "Nhu", "nhu@example.com"),
        "user-3", new UserDirectory.Person("user-3", "Sam", "sam@example.com")));

    MemberListResponse response = memberService.getMembers(trip.getId(), "owner-1");

    verify(userDirectory, times(1)).peopleById(anyCollection());
    assertEquals("Nhu", response.getMembers().get(0).getDisplayName());
    assertEquals("nhu@example.com", response.getMembers().get(0).getEmail());
    // user-2 has no profile yet: left unnamed, not an error
    assertNull(response.getMembers().get(1).getDisplayName());
    assertEquals("Sam", response.getPendingInvitations().get(0).getDisplayName());
  }

  @Test
  void aFailedLookupStillReturnsTheMemberList() {
    when(memberRepository.findByItineraryId(trip.getId())).thenReturn(List.of(member("owner-1", MemberRole.OWNER)));
    when(invitationRepository.findByItineraryId(trip.getId())).thenReturn(List.of());
    // HttpUserDirectory returns an empty map when user-service is down
    when(userDirectory.peopleById(anyCollection())).thenReturn(Map.of());

    MemberListResponse response = memberService.getMembers(trip.getId(), "owner-1");

    assertEquals(1, response.getMembers().size());
    assertNull(response.getMembers().get(0).getDisplayName());
  }

  @Test
  void theInboxListsInvitationsNewestFirstWithTripTitleAndInviter() {
    ItineraryInvitation older = invitation("user-2", MemberRole.VIEWER);
    older.setInvitedAt(Instant.parse("2026-12-01T10:00:00Z"));
    ItineraryInvitation newer = invitation("user-2", MemberRole.EDITOR);
    newer.setInvitedAt(Instant.parse("2026-12-05T10:00:00Z"));
    when(invitationRepository.findByUserId("user-2")).thenReturn(List.of(older, newer));
    when(userDirectory.peopleById(anyCollection())).thenReturn(
        Map.of("owner-1", new UserDirectory.Person("owner-1", "Nhu", "nhu@example.com")));

    List<PendingInvitationResponse> inbox = memberService.listPendingInvitations("user-2");

    assertEquals(2, inbox.size());
    assertEquals(MemberRole.EDITOR, inbox.get(0).getRole());
    assertEquals("Tokyo", inbox.get(0).getItineraryTitle());
    assertEquals("Nhu", inbox.get(0).getInviterName());
    assertEquals("owner-1", inbox.get(0).getInviterId());
  }

  private ItineraryMember member(String userId, MemberRole role) {
    ItineraryMember m = new ItineraryMember();
    m.setItinerary(trip);
    m.setUserId(userId);
    m.setRole(role);
    return m;
  }

  private ItineraryInvitation invitation(String userId, MemberRole role) {
    ItineraryInvitation i = new ItineraryInvitation();
    i.setId(UUID.randomUUID());
    i.setItinerary(trip);
    i.setUserId(userId);
    i.setRole(role);
    return i;
  }
}
