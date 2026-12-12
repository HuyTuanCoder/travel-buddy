package com.travelbuddy.itineraryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import com.travelbuddy.itineraryservice.dto.BatchUpdateDayRequest;
import com.travelbuddy.itineraryservice.dto.BatchUpdateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.BatchUpdateStopRequest;
import com.travelbuddy.itineraryservice.dto.MoveStopRequest;
import com.travelbuddy.itineraryservice.dto.UpdateStopRequest;
import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.TripStop;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Runs {@code batchUpdateItinerary} (the Draft Mode "Save") {@code moveStop} and {@code updateStop} against a real in-memory database, so that
 * column mappings and foreign keys apply. The Mockito tests in {@link ItineraryServiceTest} cannot see them.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ItineraryService.class, TimelineService.class, ItineraryMapper.class, AccessGuard.class})
class BatchUpdatePersistenceTest {

  private static final String OWNER = "owner-1";

  @Autowired private ItineraryService itineraryService;
  @Autowired private TimelineService timelineService;
  @Autowired private EntityManager entityManager;
  @MockitoBean private LocationGrpcClient locationGrpcClient;
  @MockitoBean private UserDirectory userDirectory;

  private Itinerary trip;
  private ItineraryDay first;
  private ItineraryDay second;
  private TripStop museum;

  @BeforeEach
  void saveATripWithTwoDaysAndOneStop() {
    when(locationGrpcClient.fetchPlaces(anyList())).thenReturn(Map.of());

    trip = new Itinerary();
    trip.setOwnerId(OWNER);
    trip.setTitle("Tokyo");
    trip.setTimezone("Asia/Tokyo");
    entityManager.persist(trip);

    ItineraryMember member = new ItineraryMember();
    member.setItinerary(trip);
    member.setUserId(OWNER);
    member.setRole(MemberRole.OWNER);
    entityManager.persist(member);

    first = day(1);
    second = day(2);

    museum = new TripStop();
    museum.setItineraryDay(first);
    museum.setGooglePlaceId("place-museum");
    museum.setStopType(StopType.ATTRACTION);
    museum.setVisitOrder(1);
    entityManager.persist(museum);

    entityManager.flush();
    entityManager.clear();
  }

  @Test
  void aStopMovedToAnotherDayIsSavedThere() {
    save(dayRequest(first.getId().toString(), 1), dayRequest(second.getId().toString(), 2, stopRequest(museum)));

    assertEquals(Map.of("place-museum", 2), dayNumberByPlace());
  }

  @Test
  void aDayThatStillHasStopsCanBeRemoved() {
    save(dayRequest(second.getId().toString(), 1));

    assertEquals(List.of(1), dayNumbers());
    assertEquals(Map.of(), dayNumberByPlace());
  }

  @Test
  void aStopMovedOffARemovedDaySurvives() {
    save(dayRequest(second.getId().toString(), 1, stopRequest(museum)));

    assertEquals(Map.of("place-museum", 1), dayNumberByPlace());
  }

  @Test
  void swappedDaysAreSaved() {
    save(dayRequest(second.getId().toString(), 1), dayRequest(first.getId().toString(), 2, stopRequest(museum)));

    assertEquals(Map.of("place-museum", 2), dayNumberByPlace());
  }

  @Test
  void swappingDaysThroughTheTimelineSucceedsAgainstTheUniqueDayNumberIndex() {
    timelineService.swapDays(trip.getId(), new com.travelbuddy.itineraryservice.dto.SwapDaysRequest(1, 2), OWNER);
    entityManager.flush();
    entityManager.clear();

    assertEquals(2, entityManager.find(ItineraryDay.class, first.getId()).getDayNumber());
    assertEquals(1, entityManager.find(ItineraryDay.class, second.getId()).getDayNumber());
  }

  @Test
  void aNewDayKeepsItsDate() {
    BatchUpdateDayRequest added = dayRequest("temp-day-1", 3);
    added.setScheduledDate(LocalDate.of(2026, 12, 22));

    save(dayRequest(first.getId().toString(), 1, stopRequest(museum)), dayRequest(second.getId().toString(), 2), added);

    assertEquals(
        LocalDate.of(2026, 12, 22),
        entityManager.createQuery("select d.scheduledDate from ItineraryDay d where d.dayNumber = 3", LocalDate.class)
            .getSingleResult());
  }

  @Test
  void draggingAStopToAnotherDayKeepsItsId() {
    MoveStopRequest request = new MoveStopRequest();
    request.setTargetDayId(second.getId());
    request.setTargetVisitOrder(1);

    var moved = timelineService.moveStop(museum.getId(), request, OWNER);
    entityManager.flush();
    entityManager.clear();

    assertEquals(museum.getId(), moved.getId());
    assertEquals(2, entityManager.find(TripStop.class, museum.getId()).getItineraryDay().getDayNumber());
  }

  @Test
  void aStopFieldSentAsNullIsClearedAndAMissingOneIsKept() throws Exception {
    TripStop stored = entityManager.find(TripStop.class, museum.getId());
    stored.setUserNotes("Bring cash");
    stored.setArrivalTime(LocalTime.of(9, 0));
    stored.setEstimatedCost(new BigDecimal("20.00"));
    entityManager.flush();

    // Read from JSON, because "sent as null" and "left out" only differ there
    UpdateStopRequest request =
        new ObjectMapper().readValue("{\"userNotes\":null,\"estimatedCost\":null,\"stopType\":null}", UpdateStopRequest.class);
    timelineService.updateStop(museum.getId(), request, OWNER);
    entityManager.flush();
    entityManager.clear();

    TripStop saved = entityManager.find(TripStop.class, museum.getId());
    assertNull(saved.getUserNotes());
    assertNull(saved.getEstimatedCost());
    assertEquals(LocalTime.of(9, 0), saved.getArrivalTime());
    assertEquals(StopType.ATTRACTION, saved.getStopType());
  }

  /** The body the page builds in {@code handleDraftSave}, including extra fields and temporary ids. */
  @Test
  void theJsonThePageSendsIsAccepted() {
    String json = """
        {"days":[
          {"id":"%s","dayNumber":1,"scheduledDate":null,"stops":[]},
          {"id":"%s","dayNumber":2,"scheduledDate":null,"stops":[
            {"id":"%s","visitOrder":1,"googlePlaceId":"place-museum","stopType":"ATTRACTION","userNotes":null,
             "arrivalTime":"09:00","departureTime":"10:30:00","estimatedCost":15.5}]},
          {"id":"ai-temp-day-1","dayNumber":3,"scheduledDate":"2026-12-22","stops":[
            {"id":"ai-temp-1","visitOrder":1,"googlePlaceId":"place-new","locationName":"New","stopType":"RESTAURANT",
             "userNotes":"","arrivalTime":null,"departureTime":null,"estimatedCost":null}]}
        ]}""".formatted(first.getId(), second.getId(), museum.getId());

    BatchUpdateItineraryRequest request = new ObjectMapper().readValue(json, BatchUpdateItineraryRequest.class);
    save(request.getDays().toArray(BatchUpdateDayRequest[]::new));

    assertEquals(List.of(1, 2, 3), dayNumbers());
    assertEquals(Map.of("place-museum", 2, "place-new", 3), dayNumberByPlace());
  }

  private ItineraryDay day(int number) {
    ItineraryDay day = new ItineraryDay();
    day.setItinerary(trip);
    day.setDayNumber(number);
    entityManager.persist(day);
    return day;
  }

  private static BatchUpdateStopRequest stopRequest(TripStop stop) {
    BatchUpdateStopRequest request = new BatchUpdateStopRequest();
    request.setId(stop.getId().toString());
    request.setGooglePlaceId(stop.getGooglePlaceId());
    request.setStopType(stop.getStopType());
    return request;
  }

  private static BatchUpdateDayRequest dayRequest(String id, int number, BatchUpdateStopRequest... stops) {
    BatchUpdateDayRequest request = new BatchUpdateDayRequest();
    request.setId(id);
    request.setDayNumber(number);
    request.setStops(Arrays.asList(stops));
    return request;
  }

  /** Saves, then drops Hibernate's cache so the assertions read what is really in the database. */
  private void save(BatchUpdateDayRequest... days) {
    BatchUpdateItineraryRequest request = new BatchUpdateItineraryRequest();
    request.setDays(Arrays.asList(days));
    itineraryService.batchUpdateItinerary(trip.getId(), request, OWNER);
    entityManager.flush();
    entityManager.clear();
  }

  private Map<String, Integer> dayNumberByPlace() {
    return entityManager.createQuery("select s from TripStop s", TripStop.class).getResultStream()
        .collect(Collectors.toMap(TripStop::getGooglePlaceId, stop -> stop.getItineraryDay().getDayNumber()));
  }

  private List<Integer> dayNumbers() {
    return entityManager.createQuery("select d.dayNumber from ItineraryDay d order by d.dayNumber", Integer.class)
        .getResultList();
  }
}
