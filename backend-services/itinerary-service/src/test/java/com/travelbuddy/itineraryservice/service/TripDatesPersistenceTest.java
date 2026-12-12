package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.CreateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.ItineraryDayResponse;
import com.travelbuddy.itineraryservice.dto.ItineraryDetailResponse;
import com.travelbuddy.itineraryservice.dto.ItineraryResponse;
import com.travelbuddy.itineraryservice.dto.UpdateItineraryRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.DaysHaveStopsException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.TripStop;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A trip's destination and dates against a real in-memory database: days generated on create, moved,
 * extended and shortened on update, and who may change them.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class TripDatesPersistenceTest {

  private static final String OWNER = "owner-1";
  private static final String EDITOR = "editor-1";

  @Autowired private ItineraryService itineraryService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private CreateItineraryRequest request(LocalDate start, LocalDate end) {
    CreateItineraryRequest request = new CreateItineraryRequest("Tokyo", "Asia/Tokyo");
    request.setDestinationName("Tokyo, Japan");
    request.setDestinationPlaceId("place-tokyo");
    request.setStartDate(start);
    request.setEndDate(end);
    return request;
  }

  private ItineraryResponse createTrip(LocalDate start, LocalDate end) {
    ItineraryResponse created = itineraryService.createItinerary(request(start, end), OWNER);
    entityManager.flush();
    entityManager.clear();
    return created;
  }

  private List<ItineraryDayResponse> daysOf(UUID tripId) {
    entityManager.flush();
    entityManager.clear();
    return itineraryService.getItineraryDetail(tripId, OWNER).getDays();
  }

  private void addEditor(UUID tripId) {
    ItineraryMember editor = new ItineraryMember();
    editor.setItinerary(entityManager.find(Itinerary.class, tripId));
    editor.setUserId(EDITOR);
    editor.setRole(MemberRole.EDITOR);
    entityManager.persist(editor);
    entityManager.flush();
  }

  private void addStopOnDay(UUID tripId, int dayNumber) {
    ItineraryDay day = entityManager.createQuery(
            "select d from ItineraryDay d where d.itinerary.id = :id and d.dayNumber = :n", ItineraryDay.class)
        .setParameter("id", tripId).setParameter("n", dayNumber).getSingleResult();
    TripStop stop = new TripStop();
    stop.setItineraryDay(day);
    stop.setGooglePlaceId("place-" + dayNumber);
    stop.setVisitOrder(1);
    stop.setStopType(StopType.ATTRACTION);
    entityManager.persist(stop);
    entityManager.flush();
    entityManager.clear();
  }

  private UpdateItineraryRequest moveTo(LocalDate start, LocalDate end) {
    UpdateItineraryRequest update = new UpdateItineraryRequest();
    update.setStartDate(start);
    update.setEndDate(end);
    return update;
  }

  private long stopCount() {
    return entityManager.createQuery("select count(s) from TripStop s", Long.class).getSingleResult();
  }

  @Test
  void aTripWithDatesStartsWithOneDatedDayPerDate() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));

    assertEquals("Tokyo, Japan", created.getDestinationName());
    assertEquals(LocalDate.of(2026, 11, 12), created.getStartDate());
    List<ItineraryDayResponse> days = daysOf(created.getId());
    assertEquals(5, days.size());
    for (int i = 0; i < 5; i++) {
      assertEquals(i + 1, days.get(i).getDayNumber());
      assertEquals(LocalDate.of(2026, 11, 12).plusDays(i), days.get(i).getScheduledDate());
    }
  }

  @Test
  void aOneDayTripHasOneDay() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 12));
    assertEquals(1, daysOf(created.getId()).size());
  }

  @Test
  void aTripWithoutDatesHasNoDaysAndNoDates() {
    ItineraryResponse created = createTrip(null, null);

    assertNull(created.getStartDate());
    assertNull(created.getEndDate());
    assertTrue(daysOf(created.getId()).isEmpty());
  }

  @Test
  void badRangesAreRefusedAndNothingIsSaved() {
    long before = entityManager.createQuery("select count(i) from Itinerary i", Long.class).getSingleResult();
    LocalDate day = LocalDate.of(2026, 11, 12);

    assertThrows(InvalidRequestException.class, () -> itineraryService.createItinerary(request(day, null), OWNER));
    assertThrows(InvalidRequestException.class, () -> itineraryService.createItinerary(request(null, day), OWNER));
    assertThrows(InvalidRequestException.class, () -> itineraryService.createItinerary(request(day, day.minusDays(1)), OWNER));
    assertThrows(InvalidRequestException.class, () -> itineraryService.createItinerary(request(day, day.plusDays(60)), OWNER));
    CreateItineraryRequest placeWithoutName = request(day, day);
    placeWithoutName.setDestinationName(" ");
    assertThrows(InvalidRequestException.class, () -> itineraryService.createItinerary(placeWithoutName, OWNER));

    assertEquals(before, entityManager.createQuery("select count(i) from Itinerary i", Long.class).getSingleResult());
  }

  @Test
  void theLongestAllowedTripIsSixtyDays() {
    LocalDate start = LocalDate.of(2026, 1, 1);
    ItineraryResponse created = createTrip(start, start.plusDays(59));
    assertEquals(60, daysOf(created.getId()).size());
  }

  @Test
  void movingTheRangeRedatesTheSameDaysInOrderAndKeepsTheirStops() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 14));
    addStopOnDay(created.getId(), 2);

    itineraryService.updateItinerary(created.getId(), moveTo(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3)), OWNER);

    List<ItineraryDayResponse> days = daysOf(created.getId());
    assertEquals(3, days.size());
    assertEquals(LocalDate.of(2026, 12, 1), days.get(0).getScheduledDate());
    assertEquals(LocalDate.of(2026, 12, 3), days.get(2).getScheduledDate());
    assertEquals(1, days.get(1).getStops().size());
  }

  @Test
  void aLongerRangeAppendsEmptyDatedDays() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13));

    itineraryService.updateItinerary(created.getId(), moveTo(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 15)), OWNER);

    List<ItineraryDayResponse> days = daysOf(created.getId());
    assertEquals(4, days.size());
    assertEquals(4, days.get(3).getDayNumber());
    assertEquals(LocalDate.of(2026, 11, 15), days.get(3).getScheduledDate());
    assertTrue(days.get(3).getStops().isEmpty());
  }

  @Test
  void datesCanBeAddedToATripThatHadNone() {
    ItineraryResponse created = createTrip(null, null);

    itineraryService.updateItinerary(created.getId(), moveTo(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13)), OWNER);

    assertEquals(2, daysOf(created.getId()).size());
  }

  @Test
  void aShorterRangeRemovesEmptyLastDaysWithoutAsking() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));

    itineraryService.updateItinerary(created.getId(), moveTo(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13)), OWNER);

    assertEquals(2, daysOf(created.getId()).size());
  }

  @Test
  void aShorterRangeRefusesToRemoveDaysWithStopsUntilConfirmed() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));
    addStopOnDay(created.getId(), 4);
    addStopOnDay(created.getId(), 5);
    UpdateItineraryRequest shorter = moveTo(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 14));

    DaysHaveStopsException refused =
        assertThrows(DaysHaveStopsException.class, () -> itineraryService.updateItinerary(created.getId(), shorter, OWNER));

    assertEquals(List.of(4, 5), refused.getDayNumbers());
    assertEquals(5, daysOf(created.getId()).size());
    assertEquals(2, stopCount());

    shorter.setConfirmRemoveDays(true);
    itineraryService.updateItinerary(created.getId(), shorter, OWNER);

    assertEquals(3, daysOf(created.getId()).size());
    assertEquals(0, stopCount());
  }

  @Test
  void onlyDaysThatHaveStopsAreNamedInTheRefusal() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 16));
    addStopOnDay(created.getId(), 5);

    DaysHaveStopsException refused = assertThrows(DaysHaveStopsException.class,
        () -> itineraryService.updateItinerary(created.getId(), moveTo(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13)), OWNER));

    assertEquals(List.of(5), refused.getDayNumbers());
  }

  @Test
  void anEditorCannotChangeTheDatesButCanStillRenameTheTrip() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13));
    addEditor(created.getId());

    assertThrows(AccessDeniedException.class, () -> itineraryService.updateItinerary(
        created.getId(), moveTo(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)), EDITOR));
    UpdateItineraryRequest destination = new UpdateItineraryRequest();
    destination.setDestinationName("Kyoto");
    assertThrows(AccessDeniedException.class, () -> itineraryService.updateItinerary(created.getId(), destination, EDITOR));

    UpdateItineraryRequest rename = new UpdateItineraryRequest();
    rename.setTitle("Kyoto trip");
    assertEquals("Kyoto trip", itineraryService.updateItinerary(created.getId(), rename, EDITOR).getTitle());
  }

  @Test
  void oneDateAloneOrAnEndBeforeTheStartChangesNothing() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13));
    UpdateItineraryRequest onlyStart = new UpdateItineraryRequest();
    onlyStart.setStartDate(LocalDate.of(2026, 12, 1));

    assertThrows(InvalidRequestException.class, () -> itineraryService.updateItinerary(created.getId(), onlyStart, OWNER));
    assertThrows(InvalidRequestException.class, () -> itineraryService.updateItinerary(
        created.getId(), moveTo(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 1)), OWNER));

    ItineraryDetailResponse detail = itineraryService.getItineraryDetail(created.getId(), OWNER);
    assertEquals(LocalDate.of(2026, 11, 12), detail.getStartDate());
    assertEquals(LocalDate.of(2026, 11, 12), detail.getDays().get(0).getScheduledDate());
  }

  @Test
  void theListAndDetailBothCarryTheDestinationAndDates() {
    ItineraryResponse created = createTrip(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13));

    var summary = itineraryService.listItineraries(OWNER).get(0);
    assertEquals("Tokyo, Japan", summary.getDestinationName());
    assertEquals(LocalDate.of(2026, 11, 13), summary.getEndDate());
    var detail = itineraryService.getItineraryDetail(created.getId(), OWNER);
    assertEquals("place-tokyo", detail.getDestinationPlaceId());
  }
}
