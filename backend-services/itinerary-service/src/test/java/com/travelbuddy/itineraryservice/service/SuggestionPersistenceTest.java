package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.dto.UpsertSuggestionRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.ConflictException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.CollaborationMode;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.Suggestion;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The author-side suggestion workflow against a real in-memory database and the real {@link AccessGuard}:
 * saved as you go, one suggestion per person per stop, private until sent, and the roles allowed to suggest.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class SuggestionPersistenceTest {

  private static final String OWNER = "owner-1";
  private static final String EDITOR = "editor-1";
  private static final String OTHER_EDITOR = "editor-2";
  private static final String VIEWER = "viewer-1";

  @Autowired private SuggestionRepository suggestionRepository;
  @Autowired private ItineraryDayRepository dayRepository;
  @Autowired private TripStopRepository stopRepository;
  @Autowired private AccessGuard accessGuard;
  @Autowired private ItineraryService itineraryService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private final ObjectMapper mapper = new ObjectMapper();
  private SuggestionService suggestions;
  private Itinerary trip;
  private ItineraryDay day1;
  private ItineraryDay day2;
  private TripStop louvre;

  @BeforeEach
  void saveATripWithTwoDaysAndOneStop() {
    SuggestionStaleness staleness = new SuggestionStaleness(suggestionRepository, dayRepository, stopRepository, mapper);
    suggestions = new SuggestionService(suggestionRepository, dayRepository, stopRepository, accessGuard, staleness, mapper, userDirectory);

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
    louvre = new TripStop();
    louvre.setItineraryDay(day1);
    louvre.setGooglePlaceId("louvre");
    louvre.setVisitOrder(1);
    louvre.setStopType(StopType.ATTRACTION);
    louvre.setArrivalTime(LocalTime.of(9, 0));
    louvre.setUserNotes("Book ahead");
    entityManager.persist(louvre);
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

  private UpsertSuggestionRequest request(SuggestionKind kind, UUID targetId, String contentJson) {
    UpsertSuggestionRequest request = new UpsertSuggestionRequest();
    request.setKind(kind);
    request.setTargetId(targetId);
    request.setContent(mapper.readTree(contentJson));
    return request;
  }

  private SuggestionResponse suggestTime(String user, String arrival) {
    return suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"edit\":{\"arrivalTime\":\"" + arrival + "\"}}"), user);
  }

  @Test
  void aChangeIsSavedAsUnsentAndChangingTheSameStopAgainUpdatesTheSameSuggestion() {
    SuggestionResponse first = suggestTime(EDITOR, "10:00");
    SuggestionResponse second = suggestTime(EDITOR, "11:30");

    assertEquals(SuggestionStatus.UNSENT, first.getStatus());
    assertEquals(first.getId(), second.getId());
    assertEquals("11:30", second.getContent().get("edit").get("arrivalTime").asString());
    assertEquals(1, suggestions.list(trip.getId(), EDITOR).size());
  }

  @Test
  void authorsAreNamedFromTheDirectoryAndStayUnnamedWhenItIsDown() {
    suggestTime(EDITOR, "10:00");
    suggestions.send(trip.getId(), EDITOR);

    when(userDirectory.peopleById(org.mockito.ArgumentMatchers.anyCollection()))
        .thenReturn(java.util.Map.of(EDITOR, new com.travelbuddy.itineraryservice.directory.UserDirectory.Person(EDITOR, "Alex", "alex@example.com")));
    assertEquals("Alex", suggestions.list(trip.getId(), OWNER).get(0).getAuthorName());

    // user-service down: the directory answers with an empty map and the list still loads
    when(userDirectory.peopleById(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(java.util.Map.of());
    assertNull(suggestions.list(trip.getId(), OWNER).get(0).getAuthorName());
  }

  @Test
  void twoPeopleCanEachSuggestOnTheSameStop() {
    SuggestionResponse mine = suggestTime(EDITOR, "10:00");
    SuggestionResponse theirs = suggestTime(OTHER_EDITOR, "08:00");

    assertNotEquals(mine.getId(), theirs.getId());
  }

  @Test
  void theBaseRecordsOnlyTheFieldsBeingChangedWithTheirCurrentValues() {
    SuggestionResponse made = suggestTime(EDITOR, "10:00");

    JsonNode base = mapper.readTree(suggestionRepository.findById(made.getId()).orElseThrow().getBase());

    assertEquals("09:00", base.get("edit").get("arrivalTime").asString());
    assertFalse(base.get("edit").has("userNotes"));
    assertEquals(day1.getId().toString(), base.get("dayId").asString());
  }

  @Test
  void unsentWorkIsPrivateAndSentWorkIsVisibleToEveryMember() {
    SuggestionResponse made = suggestTime(EDITOR, "10:00");

    assertTrue(suggestions.list(trip.getId(), OWNER).isEmpty());
    assertTrue(suggestions.list(trip.getId(), VIEWER).isEmpty());
    assertEquals(1, suggestions.list(trip.getId(), EDITOR).size());

    suggestions.send(trip.getId(), EDITOR);

    List<SuggestionResponse> asViewer = suggestions.list(trip.getId(), VIEWER);
    assertEquals(1, asViewer.size());
    assertEquals(made.getId(), asViewer.get(0).getId());
    assertEquals(SuggestionStatus.PENDING, asViewer.get(0).getStatus());
    assertFalse(asViewer.get(0).isMine());
    assertNull(asViewer.get(0).getSentContent());
  }

  @Test
  void editingASentSuggestionKeepsTheSentVersionUntilTheNextSend() {
    suggestTime(EDITOR, "10:00");
    suggestions.send(trip.getId(), EDITOR);

    SuggestionResponse edited = suggestTime(EDITOR, "12:00");

    assertEquals(SuggestionStatus.PENDING, edited.getStatus());
    assertTrue(edited.isHasUnsentChanges());
    assertEquals("12:00", edited.getContent().get("edit").get("arrivalTime").asString());
    assertEquals("10:00", suggestions.list(trip.getId(), OWNER).get(0).getContent().get("edit").get("arrivalTime").asString());

    suggestions.send(trip.getId(), EDITOR);

    assertEquals("12:00", suggestions.list(trip.getId(), OWNER).get(0).getContent().get("edit").get("arrivalTime").asString());
  }

  @Test
  void sendingTwiceWithNothingNewSendsNothing() {
    suggestTime(EDITOR, "10:00");

    assertEquals(1, suggestions.send(trip.getId(), EDITOR).size());
    assertEquals(0, suggestions.send(trip.getId(), EDITOR).size());
  }

  @Test
  void withdrawingHidesItAgainAndOnlyAnUnsentOneCanBeDeleted() {
    SuggestionResponse made = suggestTime(EDITOR, "10:00");
    suggestions.send(trip.getId(), EDITOR);

    assertThrows(ConflictException.class, () -> suggestions.delete(made.getId(), EDITOR));

    SuggestionResponse withdrawn = suggestions.withdraw(made.getId(), EDITOR);
    assertEquals(SuggestionStatus.UNSENT, withdrawn.getStatus());
    assertTrue(suggestions.list(trip.getId(), OWNER).isEmpty());

    suggestions.delete(made.getId(), EDITOR);
    assertTrue(suggestions.list(trip.getId(), EDITOR).isEmpty());
  }

  @Test
  void discardAllDropsUnsentOnesAndRollsSentOnesBackToWhatOthersSee() {
    suggestTime(EDITOR, "10:00");
    suggestions.send(trip.getId(), EDITOR);
    suggestTime(EDITOR, "12:00");
    suggestions.upsert(trip.getId(), request(SuggestionKind.DAY_REMOVE, day2.getId(), "{\"remove\":true}"), EDITOR);

    suggestions.discardAllUnsent(trip.getId(), EDITOR);

    List<SuggestionResponse> left = suggestions.list(trip.getId(), EDITOR);
    assertEquals(1, left.size());
    assertFalse(left.get(0).isHasUnsentChanges());
    assertEquals("10:00", left.get(0).getContent().get("edit").get("arrivalTime").asString());
  }

  @Test
  void nobodyCanTouchSomeoneElsesSuggestion() {
    SuggestionResponse made = suggestTime(EDITOR, "10:00");

    assertThrows(AccessDeniedException.class, () -> suggestions.withdraw(made.getId(), OTHER_EDITOR));
    assertThrows(AccessDeniedException.class, () -> suggestions.delete(made.getId(), OTHER_EDITOR));
    UpsertSuggestionRequest hijack = request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"remove\":true}");
    hijack.setId(made.getId());
    assertThrows(AccessDeniedException.class, () -> suggestions.upsert(trip.getId(), hijack, OTHER_EDITOR));
  }

  @Test
  void viewersAndStrangersCannotSuggestButBothEditorsAndTheOwnerCanInEitherMode() {
    assertThrows(AccessDeniedException.class, () -> suggestTime(VIEWER, "10:00"));
    assertThrows(AccessDeniedException.class, () -> suggestTime("stranger", "10:00"));

    suggestTime(OWNER, "10:00");
    trip = entityManager.find(Itinerary.class, trip.getId());
    trip.setCollaborationMode(CollaborationMode.REVIEW);
    entityManager.flush();
    suggestTime(EDITOR, "10:00");
  }

  @Test
  void aCompletedOrCancelledTripTakesNoNewSuggestions() {
    trip = entityManager.find(Itinerary.class, trip.getId());
    trip.setStatus(ItineraryStatus.COMPLETED);
    entityManager.flush();

    assertThrows(ConflictException.class, () -> suggestTime(EDITOR, "10:00"));
  }

  @Test
  void aSuggestionCannotPointAtAStopOrDayOfAnotherTrip() {
    Itinerary other = new Itinerary();
    other.setOwnerId("someone");
    other.setTitle("Rome");
    other.setTimezone("Europe/Rome");
    entityManager.persist(other);
    ItineraryDay foreignDay = new ItineraryDay();
    foreignDay.setItinerary(other);
    foreignDay.setDayNumber(1);
    entityManager.persist(foreignDay);
    TripStop foreignStop = new TripStop();
    foreignStop.setItineraryDay(foreignDay);
    foreignStop.setGooglePlaceId("colosseum");
    foreignStop.setVisitOrder(1);
    foreignStop.setStopType(StopType.ATTRACTION);
    entityManager.persist(foreignStop);
    entityManager.flush();

    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, foreignStop.getId(), "{\"remove\":true}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.DAY_REMOVE, foreignDay.getId(), "{\"remove\":true}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"move\":{\"dayId\":\"" + foreignDay.getId() + "\"}}"), EDITOR));
  }

  @Test
  void badContentIsRejected() {
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"remove\":true,\"edit\":{\"userNotes\":\"x\"}}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"edit\":{\"arrivalTime\":\"soon\"}}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"edit\":{\"stopType\":\"UNKNOWN\"}}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"replaceWith\":{\"googlePlaceId\":\"x\",\"stopType\":\"LODGING\"}}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.NEW_STOP, day1.getId(), "{\"stopType\":\"LODGING\"}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.SWAP_DAYS, day1.getId(), "{\"otherDayId\":\"" + day1.getId() + "\"}"), EDITOR));
    assertThrows(InvalidRequestException.class, () -> suggestions.upsert(trip.getId(),
        request(SuggestionKind.NEW_DAY, day1.getId(), "{}"), EDITOR));
  }

  @Test
  void clearingAFieldIsAllowedAndEveryAddIsItsOwnSuggestion() {
    SuggestionResponse clear = suggestions.upsert(trip.getId(),
        request(SuggestionKind.STOP_CHANGE, louvre.getId(), "{\"edit\":{\"userNotes\":null}}"), EDITOR);
    assertTrue(clear.getContent().get("edit").get("userNotes").isNull());

    String cafe = "{\"googlePlaceId\":\"cafe\",\"stopType\":\"RESTAURANT\"}";
    SuggestionResponse a = suggestions.upsert(trip.getId(), request(SuggestionKind.NEW_STOP, day1.getId(), cafe), EDITOR);
    SuggestionResponse b = suggestions.upsert(trip.getId(), request(SuggestionKind.NEW_STOP, day1.getId(), cafe), EDITOR);
    assertNotEquals(a.getId(), b.getId());

    SuggestionResponse day = suggestions.upsert(trip.getId(),
        request(SuggestionKind.NEW_DAY, null, "{\"scheduledDate\":\"2026-05-02\",\"stops\":[" + cafe + "]}"), EDITOR);
    assertEquals(SuggestionKind.NEW_DAY, day.getKind());
  }

  @Test
  void sendingMarksASuggestionOutdatedWhenItsTargetIsGone() {
    SuggestionResponse made = suggestTime(EDITOR, "10:00");
    stopRepository.deleteById(louvre.getId());
    entityManager.flush();
    entityManager.clear();

    assertEquals(0, suggestions.send(trip.getId(), EDITOR).size());

    Suggestion stored = suggestionRepository.findById(made.getId()).orElseThrow();
    assertEquals(SuggestionStatus.OUTDATED, stored.getStatus());
    assertNull(stored.getSentContent());
  }

  @Test
  void deletingATripDeletesItsSuggestions() {
    suggestTime(EDITOR, "10:00");
    entityManager.flush();

    itineraryService.deleteItinerary(trip.getId(), OWNER);
    entityManager.flush();

    assertTrue(suggestionRepository.findByItineraryIdOrderByCreatedAtAsc(trip.getId()).isEmpty());
  }
}
