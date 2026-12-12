package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.travelbuddy.itineraryservice.dto.ItineraryDetailResponse;
import com.travelbuddy.itineraryservice.dto.UpdateItineraryRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Checks the collaboration mode against a real in-memory database and the real {@link AccessGuard}:
 * the default, who may change it, and what each role may write in each mode.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class CollaborationModePersistenceTest {

  private static final String OWNER = "owner-1";
  private static final String EDITOR = "editor-1";
  private static final String VIEWER = "viewer-1";

  @Autowired private ItineraryService itineraryService;
  @Autowired private AccessGuard accessGuard;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private Itinerary trip;

  @BeforeEach
  void saveATripWithOneMemberOfEachRole() {
    trip = new Itinerary();
    trip.setOwnerId(OWNER);
    trip.setTitle("Kyoto");
    trip.setTimezone("Asia/Tokyo");
    entityManager.persist(trip);
    addMember(OWNER, MemberRole.OWNER);
    addMember(EDITOR, MemberRole.EDITOR);
    addMember(VIEWER, MemberRole.VIEWER);
    entityManager.flush();
    entityManager.clear();
  }

  private void addMember(String userId, MemberRole role) {
    ItineraryMember member = new ItineraryMember();
    member.setItinerary(trip);
    member.setUserId(userId);
    member.setRole(role);
    entityManager.persist(member);
  }

  private UpdateItineraryRequest switchTo(CollaborationMode mode) {
    UpdateItineraryRequest request = new UpdateItineraryRequest();
    request.setCollaborationMode(mode);
    return request;
  }

  @Test
  void aNewTripStartsOpen() {
    assertEquals(CollaborationMode.OPEN, entityManager.find(Itinerary.class, trip.getId()).getCollaborationMode());
  }

  @Test
  void onlyTheOwnerCanChangeTheMode() {
    assertThrows(AccessDeniedException.class,
        () -> itineraryService.updateItinerary(trip.getId(), switchTo(CollaborationMode.REVIEW), EDITOR));
    assertThrows(AccessDeniedException.class,
        () -> itineraryService.updateItinerary(trip.getId(), switchTo(CollaborationMode.REVIEW), VIEWER));

    var updated = itineraryService.updateItinerary(trip.getId(), switchTo(CollaborationMode.REVIEW), OWNER);

    assertEquals(CollaborationMode.REVIEW, updated.getCollaborationMode());
  }

  @Test
  void anEditorCanStillRenameTheTripInOpenModeButNotChangeItsMode() {
    UpdateItineraryRequest rename = new UpdateItineraryRequest();
    rename.setTitle("Osaka");
    assertEquals("Osaka", itineraryService.updateItinerary(trip.getId(), rename, EDITOR).getTitle());

    rename.setCollaborationMode(CollaborationMode.REVIEW);
    assertThrows(AccessDeniedException.class, () -> itineraryService.updateItinerary(trip.getId(), rename, EDITOR));
  }

  @Test
  void inReviewModeOnlyTheOwnerMayWrite() {
    itineraryService.updateItinerary(trip.getId(), switchTo(CollaborationMode.REVIEW), OWNER);

    assertDoesNotThrow(() -> accessGuard.verifyEditPermission(trip.getId(), OWNER));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyEditPermission(trip.getId(), EDITOR));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyEditPermission(trip.getId(), VIEWER));

    UpdateItineraryRequest rename = new UpdateItineraryRequest();
    rename.setTitle("Osaka");
    assertThrows(AccessDeniedException.class, () -> itineraryService.updateItinerary(trip.getId(), rename, EDITOR));
  }

  @Test
  void inOpenModeEditorsMayWriteAndViewersMayNot() {
    assertDoesNotThrow(() -> accessGuard.verifyEditPermission(trip.getId(), EDITOR));
    assertThrows(AccessDeniedException.class, () -> accessGuard.verifyEditPermission(trip.getId(), VIEWER));
  }

  @Test
  void theDetailTellsEachCallerTheModeAndTheirOwnRole() {
    itineraryService.updateItinerary(trip.getId(), switchTo(CollaborationMode.REVIEW), OWNER);

    ItineraryDetailResponse forEditor = itineraryService.getItineraryDetail(trip.getId(), EDITOR);
    ItineraryDetailResponse forViewer = itineraryService.getItineraryDetail(trip.getId(), VIEWER);

    assertEquals(CollaborationMode.REVIEW, forEditor.getCollaborationMode());
    assertEquals(MemberRole.EDITOR, forEditor.getRole());
    assertEquals(MemberRole.VIEWER, forViewer.getRole());
  }
}
