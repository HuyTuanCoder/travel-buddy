package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.dto.UpsertSuggestionRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.OutdatedSuggestionException;
import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.SuggestionKind;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import com.travelbuddy.itineraryservice.model.TripStop;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.repository.SuggestionRepository;
import com.travelbuddy.itineraryservice.repository.TripStopRepository;
import jakarta.persistence.EntityManager;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/**
 * Accepting and rejecting suggestions against a real in-memory database: what each kind changes in the itinerary,
 * who may review, the sent version being the one applied, and when a suggestion becomes outdated.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class SuggestionReviewPersistenceTest {

  private static final String OWNER = "owner-1";
  private static final String EDITOR = "editor-1";
  private static final String OTHER_EDITOR = "editor-2";
  private static final String VIEWER = "viewer-1";

  @Autowired private SuggestionRepository suggestionRepository;
  @Autowired private ItineraryDayRepository dayRepository;
  @Autowired private TripStopRepository stopRepository;
  @Autowired private AccessGuard accessGuard;
  @Autowired private TimelineService timelineService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private final ObjectMapper mapper = new ObjectMapper();
  private SuggestionService suggestions;
  private SuggestionReviewService review;
  private Itinerary trip;
  private ItineraryDay day1;
  private ItineraryDay day2;
  private TripStop louvre;
  private TripStop museum;

  @BeforeEach
  void saveATripWithTwoDaysAndTwoStops() {
    SuggestionStaleness staleness = new SuggestionStaleness(suggestionRepository, dayRepository, stopRepository, mapper);
    suggestions = new SuggestionService(suggestionRepository, dayRepository, stopRepository, accessGuard, staleness, mapper, userDirectory);
    review = new SuggestionReviewService(
        suggestionRepository, dayRepository, stopRepository, timelineService, accessGuard, staleness, mapper);

    trip = new Itinerary();
    trip.setOwnerId(OWNER);
    trip.setTitle("Paris");
    trip.setTimezone("Europe/Paris");
    entityManager.persist(trip);
    for (String[] member : new String[][] {
        {OWNER, "OWNER"}, {EDITOR, "EDITOR"}, {OTHER_EDITOR, "EDITOR"}, {VIEWER, "VIEWER"}}) {
      ItineraryMember row = new ItineraryMember();
      row.setItinerary(trip);
      row.setUserId(member[0]);
      row.setRole(MemberRole.valueOf(member[1]));
      entityManager.persist(row);
    }
    day1 = newDay(1);
    day2 = newDay(2);
    louvre = newStop(day1, "louvre", 1);
    louvre.setArrivalTime(LocalTime.of(9, 0));
    louvre.setUserNotes("Book ahead");
    museum = newStop(day1, "museum", 2);
    entityManager.flush();
    entityManager.clear();
  }

  private ItineraryDay newDay(int number) {
    ItineraryDay day = new ItineraryDay();
    day.setItinerary(trip);
    day.setDayNumber(number);
    entityManager.persist(day);
    return day;
  }

  private TripStop newStop(ItineraryDay day, String place, int order) {
    TripStop stop = new TripStop();
    stop.setItineraryDay(day);
    stop.setGooglePlaceId(place);
    stop.setVisitOrder(order);
    stop.setStopType(StopType.ATTRACTION);
    entityManager.persist(stop);
    return stop;
  }

  private SuggestionResponse suggestAndSend(String user, SuggestionKind kind, UUID target, String contentJson) {
    UpsertSuggestionRequest request = new UpsertSuggestionRequest();
    request.setKind(kind);
    request.setTargetId(target);
    request.setContent(mapper.readTree(contentJson));
    SuggestionResponse made = suggestions.upsert(trip.getId(), request, user);
    suggestions.send(trip.getId(), user);
    return made;
  }

  private TripStop reload(TripStop stop) {
    entityManager.flush();
    entityManager.clear();
    return stopRepository.findById(stop.getId()).orElseThrow();
  }

  private List<String> placesOnDay(ItineraryDay day) {
    entityManager.flush();
    entityManager.clear();
    return stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(day.getId()).stream()
        .map(TripStop::getGooglePlaceId).collect(Collectors.toList());
  }

  private SuggestionStatus statusOf(SuggestionResponse made) {
    entityManager.flush();
    entityManager.clear();
    return suggestionRepository.findById(made.getId()).orElseThrow().getStatus();
  }

  // ---------- applying ----------

  @Test
  void acceptingAnEditChangesOnlyThatField() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:30\"}}");

    SuggestionResponse accepted = review.accept(made.getId(), OWNER);

    assertEquals(SuggestionStatus.ACCEPTED, accepted.getStatus());
    assertEquals(OWNER, accepted.getResolvedBy());
    TripStop stop = reload(louvre);
    assertEquals(LocalTime.of(10, 30), stop.getArrivalTime());
    assertEquals("Book ahead", stop.getUserNotes());
  }

  @Test
  void acceptingAnEditThatClearsAFieldClearsIt() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"userNotes\":null,\"arrivalTime\":null}}");

    review.accept(made.getId(), OWNER);

    TripStop stop = reload(louvre);
    assertNull(stop.getUserNotes());
    assertNull(stop.getArrivalTime());
  }

  @Test
  void theSentVersionIsAppliedNotTheAuthorsNewerUnsentEdits() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");
    UpsertSuggestionRequest newer = new UpsertSuggestionRequest();
    newer.setKind(SuggestionKind.STOP_CHANGE);
    newer.setTargetId(louvre.getId());
    newer.setContent(mapper.readTree("{\"edit\":{\"arrivalTime\":\"15:00\"}}"));
    suggestions.upsert(trip.getId(), newer, EDITOR);

    review.accept(made.getId(), OWNER);

    assertEquals(LocalTime.of(10, 0), reload(louvre).getArrivalTime());
  }

  @Test
  void acceptingARemovalRemovesTheStop() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"remove\":true}");

    review.accept(made.getId(), OWNER);

    assertEquals(List.of("museum"), placesOnDay(day1));
  }

  @Test
  void acceptingAReplacementPutsTheNewPlaceWhereTheOldOneWas() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"remove\":true,\"replaceWith\":{\"googlePlaceId\":\"orsay\",\"stopType\":\"ATTRACTION\"}}");

    review.accept(made.getId(), OWNER);

    assertEquals(List.of("orsay", "museum"), placesOnDay(day1));
  }

  @Test
  void acceptingAMoveMovesTheStopAndKeepsItsId() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"move\":{\"dayId\":\"" + day2.getId() + "\"}}");

    review.accept(made.getId(), OWNER);

    assertEquals(day2.getId(), reload(louvre).getItineraryDay().getId());
  }

  @Test
  void acceptingANewStopAddsItToTheDay() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.NEW_STOP, day2.getId(),
        "{\"googlePlaceId\":\"cafe\",\"stopType\":\"RESTAURANT\",\"arrivalTime\":\"12:00\",\"estimatedCost\":\"18.50\"}");

    review.accept(made.getId(), OWNER);

    List<TripStop> stops = stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(day2.getId());
    assertEquals(1, stops.size());
    assertEquals(StopType.RESTAURANT, stops.get(0).getStopType());
    assertEquals(LocalTime.of(12, 0), stops.get(0).getArrivalTime());
  }

  @Test
  void acceptingANewDayAddsTheDayWithItsStops() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.NEW_DAY, null,
        "{\"scheduledDate\":\"2026-05-03\",\"stops\":[{\"googlePlaceId\":\"versailles\",\"stopType\":\"ATTRACTION\"}]}");

    review.accept(made.getId(), OWNER);

    entityManager.flush();
    entityManager.clear();
    List<ItineraryDay> days = dayRepository.findByItineraryIdOrderByDayNumberAsc(trip.getId());
    assertEquals(3, days.size());
    assertEquals("2026-05-03", days.get(2).getScheduledDate().toString());
    assertEquals(1, stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(days.get(2).getId()).size());
  }

  @Test
  void acceptingADayRemovalRemovesTheDay() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.DAY_REMOVE, day2.getId(), "{\"remove\":true}");

    review.accept(made.getId(), OWNER);

    entityManager.flush();
    entityManager.clear();
    assertEquals(1, dayRepository.findByItineraryIdOrderByDayNumberAsc(trip.getId()).size());
  }

  @Test
  void acceptingASwapSwapsTheDayNumbers() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.SWAP_DAYS, day1.getId(),
        "{\"otherDayId\":\"" + day2.getId() + "\"}");

    review.accept(made.getId(), OWNER);

    entityManager.flush();
    entityManager.clear();
    assertEquals(2, dayRepository.findById(day1.getId()).orElseThrow().getDayNumber());
    assertEquals(1, dayRepository.findById(day2.getId()).orElseThrow().getDayNumber());
  }

  // ---------- rejecting and who may review ----------

  @Test
  void rejectingChangesNothingInTheItinerary() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"remove\":true}");

    SuggestionResponse rejected = review.reject(made.getId(), OWNER);

    assertEquals(SuggestionStatus.REJECTED, rejected.getStatus());
    assertEquals(List.of("louvre", "museum"), placesOnDay(day1));
  }

  @Test
  void onlySomeoneWhoCanWriteMayReviewAndTheAuthorMayReviewTheirOwn() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");

    assertThrows(AccessDeniedException.class, () -> review.accept(made.getId(), VIEWER));
    assertThrows(AccessDeniedException.class, () -> review.reject(made.getId(), "stranger"));

    // In Review mode editors only suggest, so an editor cannot accept even their own
    trip = entityManager.find(Itinerary.class, trip.getId());
    trip.setCollaborationMode(CollaborationMode.REVIEW);
    entityManager.flush();
    assertThrows(AccessDeniedException.class, () -> review.accept(made.getId(), EDITOR));

    trip.setCollaborationMode(CollaborationMode.OPEN);
    entityManager.flush();
    assertEquals(SuggestionStatus.ACCEPTED, review.accept(made.getId(), EDITOR).getStatus());
  }

  @Test
  void anUnsentSuggestionCannotBeAcceptedAndASecondReviewerIsToldItIsResolved() {
    UpsertSuggestionRequest unsent = new UpsertSuggestionRequest();
    unsent.setKind(SuggestionKind.STOP_CHANGE);
    unsent.setTargetId(louvre.getId());
    unsent.setContent(mapper.readTree("{\"remove\":true}"));
    SuggestionResponse notSent = suggestions.upsert(trip.getId(), unsent, EDITOR);
    assertThrows(ConflictException.class, () -> review.accept(notSent.getId(), OWNER));

    SuggestionResponse sent = suggestAndSend(OTHER_EDITOR, SuggestionKind.STOP_CHANGE, museum.getId(), "{\"remove\":true}");
    review.accept(sent.getId(), OWNER);

    assertThrows(ConflictException.class, () -> review.accept(sent.getId(), OWNER));
    assertThrows(ConflictException.class, () -> review.reject(sent.getId(), OWNER));
  }

  // ---------- outdated ----------

  @Test
  void acceptingOneSuggestionOutdatesAnotherThatChangesTheSameField() {
    SuggestionResponse first = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");
    SuggestionResponse second = suggestAndSend(OTHER_EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"11:00\"}}");

    review.accept(first.getId(), OWNER);

    assertEquals(SuggestionStatus.OUTDATED, statusOf(second));
    assertThrows(ConflictException.class, () -> review.accept(second.getId(), OWNER));
    assertEquals(LocalTime.of(10, 0), reload(louvre).getArrivalTime());
  }

  @Test
  void suggestionsOnDifferentFieldsOfTheSameStopStayPending() {
    SuggestionResponse time = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");
    SuggestionResponse notes = suggestAndSend(OTHER_EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"userNotes\":\"Go early\"}}");

    review.accept(time.getId(), OWNER);
    review.accept(notes.getId(), OWNER);

    TripStop stop = reload(louvre);
    assertEquals(LocalTime.of(10, 0), stop.getArrivalTime());
    assertEquals("Go early", stop.getUserNotes());
  }

  @Test
  void aDirectEditOutdatesASuggestionThatChangedTheSameValue() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");
    TripStop live = stopRepository.findById(louvre.getId()).orElseThrow();
    live.setArrivalTime(LocalTime.of(8, 0));
    entityManager.flush();

    List<SuggestionResponse> listed = suggestions.list(trip.getId(), OWNER);

    assertEquals(SuggestionStatus.OUTDATED, listed.get(0).getStatus());
    assertEquals(made.getId(), listed.get(0).getId());
  }

  @Test
  void aSuggestionOnAStopThatWasDeletedIsOutdatedAndAcceptingItSaysSo() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"edit\":{\"arrivalTime\":\"10:00\"}}");
    stopRepository.deleteById(louvre.getId());
    entityManager.flush();
    entityManager.clear();

    assertThrows(OutdatedSuggestionException.class, () -> review.accept(made.getId(), OWNER));
    assertEquals(SuggestionStatus.OUTDATED, statusOf(made));
  }

  @Test
  void aMoveIsOutdatedOnceTheStopWasMovedElsewhere() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.STOP_CHANGE, louvre.getId(),
        "{\"move\":{\"dayId\":\"" + day2.getId() + "\"}}");
    TripStop live = stopRepository.findById(louvre.getId()).orElseThrow();
    live.setItineraryDay(dayRepository.findById(day2.getId()).orElseThrow());
    entityManager.flush();

    assertThrows(OutdatedSuggestionException.class, () -> review.accept(made.getId(), OWNER));
  }

  @Test
  void aSwapIsOutdatedOnceEitherDayChangedNumber() {
    SuggestionResponse made = suggestAndSend(EDITOR, SuggestionKind.SWAP_DAYS, day1.getId(),
        "{\"otherDayId\":\"" + day2.getId() + "\"}");
    ItineraryDay live = dayRepository.findById(day2.getId()).orElseThrow();
    live.setDayNumber(7);
    entityManager.flush();

    assertTrue(suggestions.list(trip.getId(), OWNER).stream()
        .anyMatch(s -> s.getId().equals(made.getId()) && s.getStatus() == SuggestionStatus.OUTDATED));
  }
}
