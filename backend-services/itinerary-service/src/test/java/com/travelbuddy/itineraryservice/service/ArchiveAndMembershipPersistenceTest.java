package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.CreateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.ItinerarySummaryResponse;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Archiving is a personal flag on the member row: it hides a trip from one person's list and touches nothing
 * else. The membership lookup is what expense-service uses to decide who may see a trip's money.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class ArchiveAndMembershipPersistenceTest {

  private static final String OWNER = "owner-1";
  private static final String VIEWER = "viewer-1";
  private static final String STRANGER = "stranger-1";

  @Autowired private ItineraryService itineraryService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private UUID createTripWithViewer() {
    UUID tripId = itineraryService.createItinerary(new CreateItineraryRequest("Lisbon", "Europe/Lisbon"), OWNER).getId();
    ItineraryMember viewer = new ItineraryMember();
    viewer.setItinerary(entityManager.getReference(Itinerary.class, tripId));
    viewer.setUserId(VIEWER);
    viewer.setRole(MemberRole.VIEWER);
    entityManager.persist(viewer);
    entityManager.flush();
    entityManager.clear();
    return tripId;
  }

  private ItinerarySummaryResponse summaryFor(String userId) {
    entityManager.flush();
    entityManager.clear();
    return itineraryService.listItineraries(userId).get(0);
  }

  @Test
  void archivingHidesTheTripForTheCallerOnly() {
    UUID tripId = createTripWithViewer();

    itineraryService.setArchived(tripId, OWNER, true);

    assertTrue(summaryFor(OWNER).isArchived());
    assertFalse(summaryFor(VIEWER).isArchived());
    assertTrue(itineraryService.getItineraryDetail(tripId, OWNER).isArchived());
    assertFalse(itineraryService.getItineraryDetail(tripId, VIEWER).isArchived());
  }

  @Test
  void restoringClearsTheFlag() {
    UUID tripId = createTripWithViewer();
    itineraryService.setArchived(tripId, OWNER, true);

    itineraryService.setArchived(tripId, OWNER, false);

    assertFalse(summaryFor(OWNER).isArchived());
  }

  @Test
  void archivingTwiceKeepsTheFirstTimestamp() {
    UUID tripId = createTripWithViewer();
    itineraryService.setArchived(tripId, OWNER, true);
    entityManager.flush();
    Instant first = entityManager.createQuery(
            "select m.archivedAt from ItineraryMember m where m.itinerary.id = :id and m.userId = :u", Instant.class)
        .setParameter("id", tripId).setParameter("u", OWNER).getSingleResult();

    itineraryService.setArchived(tripId, OWNER, true);
    entityManager.flush();
    entityManager.clear();

    Instant second = entityManager.createQuery(
            "select m.archivedAt from ItineraryMember m where m.itinerary.id = :id and m.userId = :u", Instant.class)
        .setParameter("id", tripId).setParameter("u", OWNER).getSingleResult();
    assertEquals(first, second);
  }

  @Test
  void aViewerCanArchiveButAStrangerCannot() {
    UUID tripId = createTripWithViewer();

    itineraryService.setArchived(tripId, VIEWER, true);

    assertTrue(summaryFor(VIEWER).isArchived());
    assertThrows(AccessDeniedException.class, () -> itineraryService.setArchived(tripId, STRANGER, true));
    assertThrows(ItineraryNotFoundException.class,
        () -> itineraryService.setArchived(UUID.randomUUID(), OWNER, true));
  }

  @Test
  void membershipAnswersTheRoleOrRefuses() {
    UUID tripId = createTripWithViewer();

    assertEquals(MemberRole.OWNER, itineraryService.membershipRole(tripId, OWNER));
    assertEquals(MemberRole.VIEWER, itineraryService.membershipRole(tripId, VIEWER));
    assertThrows(AccessDeniedException.class, () -> itineraryService.membershipRole(tripId, STRANGER));
    assertThrows(ItineraryNotFoundException.class,
        () -> itineraryService.membershipRole(UUID.randomUUID(), OWNER));
  }
}
