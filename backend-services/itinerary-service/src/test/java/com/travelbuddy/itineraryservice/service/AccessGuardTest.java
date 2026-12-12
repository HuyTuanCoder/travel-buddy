package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.repository.ItineraryMemberRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * MC/DC unit tests for {@link AccessGuard} covering resource existence and role-based gates.
 */
@ExtendWith(MockitoExtension.class)
class AccessGuardTest {

  @Mock
  private ItineraryRepository itineraryRepository;

  @Mock
  private ItineraryMemberRepository memberRepository;

  private AccessGuard accessGuard;
  private UUID tripId;

  @BeforeEach
  void setUp() {
    accessGuard = new AccessGuard(itineraryRepository, memberRepository);
    tripId = UUID.randomUUID();
  }

  private ItineraryMember memberWithRole(MemberRole role) {
    ItineraryMember member = new ItineraryMember();
    member.setUserId("user-1");
    member.setRole(role);
    return member;
  }

  @Test
  void findItinerary_throwsNotFoundWhenMissing() {
    when(itineraryRepository.findById(tripId)).thenReturn(Optional.empty());

    assertThrows(ItineraryNotFoundException.class, () -> accessGuard.findItinerary(tripId));
  }

  @Test
  void verifyItineraryExists_passesWhenPresentAndThrowsWhenMissing() {
    when(itineraryRepository.existsById(tripId)).thenReturn(true, false);

    assertDoesNotThrow(() -> accessGuard.verifyItineraryExists(tripId));
    assertThrows(ItineraryNotFoundException.class, () -> accessGuard.verifyItineraryExists(tripId));
  }

  private Itinerary tripIn(CollaborationMode mode) {
    Itinerary itinerary = new Itinerary();
    itinerary.setId(tripId);
    itinerary.setCollaborationMode(mode);
    return itinerary;
  }

  @ParameterizedTest
  @EnumSource(CollaborationMode.class)
  void verifyEditPermission_ownerMayAlwaysEdit(CollaborationMode mode) {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "user-1"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.OWNER)));

    assertDoesNotThrow(() -> accessGuard.verifyEditPermission(tripId, "user-1"));
  }

  @Test
  void verifyEditPermission_editorMayEditOnlyInOpenMode() {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "user-1"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.EDITOR)));
    when(itineraryRepository.findById(tripId))
        .thenReturn(Optional.of(tripIn(CollaborationMode.OPEN)), Optional.of(tripIn(CollaborationMode.REVIEW)));

    assertDoesNotThrow(() -> accessGuard.verifyEditPermission(tripId, "user-1"));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyEditPermission(tripId, "user-1"));
  }

  @Test
  void verifyEditPermission_deniesViewerAndNonMember() {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "viewer-1"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.VIEWER)));
    when(memberRepository.findByItineraryIdAndUserId(tripId, "stranger"))
        .thenReturn(Optional.empty());

    assertThrows(AccessDeniedException.class,
        () -> accessGuard.verifyEditPermission(tripId, "viewer-1"));
    assertThrows(AccessDeniedException.class,
        () -> accessGuard.verifyEditPermission(tripId, "stranger"));
  }

  @ParameterizedTest
  @EnumSource(value = MemberRole.class, names = {"OWNER", "EDITOR"})
  void verifyAiAccess_allowsOwnerAndEditorInAnyMode(MemberRole role) {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "user-1"))
        .thenReturn(Optional.of(memberWithRole(role)));

    assertDoesNotThrow(() -> accessGuard.verifyAiAccess(tripId, "user-1"));
  }

  @Test
  void verifyAiAccess_deniesViewerAndNonMember() {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "viewer-1"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.VIEWER)));
    when(memberRepository.findByItineraryIdAndUserId(tripId, "stranger")).thenReturn(Optional.empty());

    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyAiAccess(tripId, "viewer-1"));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyAiAccess(tripId, "stranger"));
  }

  @Test
  void verifyOwnership_allowsOwnerAndDeniesEditorOrViewer() {
    when(memberRepository.findByItineraryIdAndUserId(tripId, "owner"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.OWNER)));
    when(memberRepository.findByItineraryIdAndUserId(tripId, "editor"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.EDITOR)));
    when(memberRepository.findByItineraryIdAndUserId(tripId, "viewer"))
        .thenReturn(Optional.of(memberWithRole(MemberRole.VIEWER)));

    assertDoesNotThrow(() -> accessGuard.verifyOwnership(tripId, "owner"));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyOwnership(tripId, "editor"));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyOwnership(tripId, "viewer"));
  }

  @Test
  void findItinerary_returnsEntityWhenPresent() {
    Itinerary itinerary = new Itinerary();
    itinerary.setId(tripId);
    when(itineraryRepository.findById(tripId)).thenReturn(Optional.of(itinerary));

    assertEquals(tripId, accessGuard.findItinerary(tripId).getId());
  }
}
