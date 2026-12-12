package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.dto.AddDayRequest;
import com.travelbuddy.itineraryservice.dto.AddStopRequest;
import com.travelbuddy.itineraryservice.dto.MoveStopRequest;
import com.travelbuddy.itineraryservice.dto.ReorderStopsRequest;
import com.travelbuddy.itineraryservice.dto.SwapDaysRequest;
import com.travelbuddy.itineraryservice.dto.TripStopResponse;
import com.travelbuddy.itineraryservice.dto.UpdateStopRequest;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.TripStop;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.repository.TripStopRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TimelineService} verifying 1-based visitOrder invariants,
 * safe day swapping, and N+1 gRPC prevention.
 */
@ExtendWith(MockitoExtension.class)
class TimelineServiceTest {

  @Mock
  private ItineraryDayRepository dayRepository;

  @Mock
  private TripStopRepository stopRepository;

  @Mock
  private AccessGuard accessGuard;

  @Mock
  private LocationGrpcClient locationGrpcClient;

  private TimelineService timelineService;
  private Itinerary itinerary;
  private ItineraryDay day1;
  private ItineraryDay day2;

  @BeforeEach
  void setUp() {
    timelineService = new TimelineService(
        dayRepository, stopRepository, new ItineraryMapper(), accessGuard, locationGrpcClient);
    itinerary = new Itinerary();
    itinerary.setId(UUID.randomUUID());

    day1 = new ItineraryDay();
    day1.setId(UUID.randomUUID());
    day1.setItinerary(itinerary);
    day1.setDayNumber(1);

    day2 = new ItineraryDay();
    day2.setId(UUID.randomUUID());
    day2.setItinerary(itinerary);
    day2.setDayNumber(2);
  }

  @Test
  void addDay_startsAtDayOneAndAppendsNext() {
    when(accessGuard.findItinerary(itinerary.getId())).thenReturn(itinerary);
    when(dayRepository.findMaxDayNumberByItineraryId(itinerary.getId()))
        .thenReturn(Optional.empty(), Optional.of(2));
    when(dayRepository.save(any(ItineraryDay.class))).thenAnswer(inv -> {
      ItineraryDay d = inv.getArgument(0);
      d.setId(UUID.randomUUID());
      return d;
    });

    AddDayRequest req = new AddDayRequest();
    req.setScheduledDate(LocalDate.of(2026, 11, 1));

    var added1 = timelineService.addDay(itinerary.getId(), req, "u1");
    assertEquals(1, added1.getDayNumber());
    assertEquals(LocalDate.of(2026, 11, 1), added1.getScheduledDate());
    assertEquals(3, timelineService.addDay(itinerary.getId(), req, "u1").getDayNumber());

    ArgumentCaptor<ItineraryDay> savedDays = ArgumentCaptor.forClass(ItineraryDay.class);
    verify(dayRepository, times(2)).save(savedDays.capture());
    assertEquals(itinerary, savedDays.getAllValues().get(0).getItinerary());
    verify(accessGuard, times(2)).verifyEditPermission(itinerary.getId(), "u1");
  }

  @Test
  void removeDay_cascadesStopsThenDay() {
    when(dayRepository.findById(day1.getId())).thenReturn(Optional.of(day1));

    timelineService.removeDay(day1.getId(), "u1");

    verify(accessGuard).verifyEditPermission(itinerary.getId(), "u1");
    InOrder order = inOrder(stopRepository, dayRepository);
    order.verify(stopRepository).deleteByDayId(day1.getId());
    order.verify(dayRepository).delete(day1);

    UUID missingDayId = UUID.randomUUID();
    when(dayRepository.findById(missingDayId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.removeDay(missingDayId, "u1"));
  }

  @Test
  void addStop_startsAtVisitOrderOneAndIncrements() {
    when(dayRepository.findById(day1.getId())).thenReturn(Optional.of(day1));
    when(stopRepository.findMaxVisitOrderByDayId(day1.getId()))
        .thenReturn(Optional.empty(), Optional.of(1));
    when(stopRepository.save(any(TripStop.class))).thenAnswer(inv -> {
      TripStop s = inv.getArgument(0);
      s.setId(UUID.randomUUID());
      return s;
    });
    when(locationGrpcClient.fetchPlaces(any())).thenReturn(Collections.emptyMap());

    AddStopRequest req = new AddStopRequest();
    req.setGooglePlaceId("ChIJ-1");
    req.setStopType(StopType.ATTRACTION);
    req.setArrivalTime(LocalTime.of(9, 0));
    req.setDepartureTime(LocalTime.of(10, 30));
    req.setEstimatedCost(new BigDecimal("12.50"));
    req.setUserNotes("Morning entry");

    TripStopResponse firstAdded = timelineService.addStop(day1.getId(), req, "u1");
    assertEquals(1, firstAdded.getVisitOrder());
    assertEquals("ChIJ-1", firstAdded.getGooglePlaceId());
    assertEquals(StopType.ATTRACTION, firstAdded.getStopType());
    assertEquals(LocalTime.of(9, 0), firstAdded.getArrivalTime());
    assertEquals(LocalTime.of(10, 30), firstAdded.getDepartureTime());
    assertEquals(new BigDecimal("12.50"), firstAdded.getEstimatedCost());
    assertEquals("Morning entry", firstAdded.getUserNotes());
    assertEquals(2, timelineService.addStop(day1.getId(), req, "u1").getVisitOrder());

    AddStopRequest noPlaceReq = new AddStopRequest();
    noPlaceReq.setStopType(StopType.TRANSIT);
    assertEquals(2, timelineService.addStop(day1.getId(), noPlaceReq, "u1").getVisitOrder());

    ArgumentCaptor<TripStop> savedStops = ArgumentCaptor.forClass(TripStop.class);
    verify(stopRepository, times(3)).save(savedStops.capture());
    assertEquals(day1, savedStops.getAllValues().get(0).getItineraryDay());
    verify(accessGuard, times(3)).verifyEditPermission(itinerary.getId(), "u1");

    UUID missingDayId = UUID.randomUUID();
    when(dayRepository.findById(missingDayId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.addStop(missingDayId, req, "u1"));
  }

  @Test
  void updateAndRemoveStop_applyPartialUpdatesAndThrowWhenMissing() {
    UUID stopId = UUID.randomUUID();
    TripStop existing = new TripStop();
    existing.setId(stopId);
    existing.setItineraryDay(day1);
    existing.setGooglePlaceId("ChIJ-old");
    existing.setStopType(StopType.ATTRACTION);
    existing.setVisitOrder(1);

    when(stopRepository.findById(stopId)).thenReturn(Optional.of(existing));
    when(stopRepository.save(existing)).thenReturn(existing);
    when(locationGrpcClient.fetchPlaces(List.of("ChIJ-new"))).thenReturn(Collections.emptyMap());

    UpdateStopRequest update = new UpdateStopRequest();
    update.setGooglePlaceId("ChIJ-new");
    update.setStopType(StopType.RESTAURANT);
    update.setArrivalTime(LocalTime.of(12, 0));
    update.setDepartureTime(LocalTime.of(13, 30));
    update.setEstimatedCost(new BigDecimal("25.50"));
    update.setUserNotes("Lunch");

    TripStopResponse res = timelineService.updateStop(stopId, update, "u1");
    assertEquals("ChIJ-new", res.getGooglePlaceId());
    assertEquals(StopType.RESTAURANT, res.getStopType());
    assertEquals(LocalTime.of(12, 0), res.getArrivalTime());
    assertEquals(LocalTime.of(13, 30), res.getDepartureTime());
    assertEquals(new BigDecimal("25.50"), res.getEstimatedCost());
    assertEquals("Lunch", res.getUserNotes());

    // Partial update with all nulls preserves existing fields
    existing.setGooglePlaceId(null);
    TripStopResponse noopRes = timelineService.updateStop(stopId, new UpdateStopRequest(), "u1");
    assertEquals(StopType.RESTAURANT, noopRes.getStopType());
    assertEquals(LocalTime.of(12, 0), noopRes.getArrivalTime());
    assertEquals(LocalTime.of(13, 30), noopRes.getDepartureTime());
    assertEquals(new BigDecimal("25.50"), noopRes.getEstimatedCost());
    assertEquals("Lunch", noopRes.getUserNotes());

    timelineService.removeStop(stopId, "u1");
    verify(stopRepository).delete(existing);
    verify(accessGuard, times(3)).verifyEditPermission(itinerary.getId(), "u1");

    UUID missingId = UUID.randomUUID();
    when(stopRepository.findById(missingId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.updateStop(missingId, update, "u1"));
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.removeStop(missingId, "u1"));
  }

  @Test
  void moveStop_shiftsTargetStopsUsingOneBasedVisitOrderAndRejectsCrossTrip() {
    UUID stopId = UUID.randomUUID();
    TripStop oldStop = new TripStop();
    oldStop.setId(stopId);
    oldStop.setItineraryDay(day1);
    oldStop.setGooglePlaceId("ChIJ-move");
    oldStop.setStopType(StopType.RESTAURANT);
    oldStop.setArrivalTime(LocalTime.of(18, 0));
    oldStop.setDepartureTime(LocalTime.of(19, 30));
    oldStop.setEstimatedCost(new BigDecimal("55.00"));
    oldStop.setUserNotes("Dinner reservation");

    TripStop targetExisting1 = new TripStop();
    targetExisting1.setId(UUID.randomUUID());
    targetExisting1.setItineraryDay(day2);
    targetExisting1.setVisitOrder(1);

    TripStop targetExisting2 = new TripStop();
    targetExisting2.setId(UUID.randomUUID());
    targetExisting2.setItineraryDay(day2);
    targetExisting2.setVisitOrder(2);

    when(stopRepository.findById(stopId)).thenReturn(Optional.of(oldStop));
    when(dayRepository.findById(day2.getId())).thenReturn(Optional.of(day2));
    when(stopRepository.save(any(TripStop.class))).thenAnswer(inv -> {
      TripStop s = inv.getArgument(0);
      if (s.getId() == null) s.setId(UUID.randomUUID());
      return s;
    });
    when(stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(day2.getId()))
        .thenReturn(List.of(targetExisting1, targetExisting2));
    when(locationGrpcClient.fetchPlaces(any())).thenReturn(Collections.emptyMap());

    MoveStopRequest req = new MoveStopRequest();
    req.setTargetDayId(day2.getId());
    req.setTargetVisitOrder(1);

    TripStopResponse moved = timelineService.moveStop(stopId, req, "u1");

    assertEquals(1, moved.getVisitOrder());
    assertEquals(StopType.RESTAURANT, moved.getStopType());
    assertEquals(LocalTime.of(18, 0), moved.getArrivalTime());
    assertEquals(LocalTime.of(19, 30), moved.getDepartureTime());
    assertEquals(new BigDecimal("55.00"), moved.getEstimatedCost());
    assertEquals("Dinner reservation", moved.getUserNotes());
    assertEquals(2, targetExisting1.getVisitOrder());
    assertEquals(3, targetExisting2.getVisitOrder());
    assertEquals(stopId, moved.getId());
    verify(stopRepository, never()).delete(any(TripStop.class));
    ArgumentCaptor<TripStop> moveSavedCaptor = ArgumentCaptor.forClass(TripStop.class);
    verify(stopRepository, times(3)).save(moveSavedCaptor.capture());
    assertEquals(day2, moveSavedCaptor.getAllValues().get(0).getItineraryDay());

    // Cross-itinerary move guard
    Itinerary otherTrip = new Itinerary();
    otherTrip.setId(UUID.randomUUID());
    ItineraryDay foreignDay = new ItineraryDay();
    foreignDay.setId(UUID.randomUUID());
    foreignDay.setItinerary(otherTrip);
    when(dayRepository.findById(foreignDay.getId())).thenReturn(Optional.of(foreignDay));

    MoveStopRequest badReq = new MoveStopRequest();
    badReq.setTargetDayId(foreignDay.getId());
    assertThrows(InvalidRequestException.class, () -> timelineService.moveStop(stopId, badReq, "u1"));

    // Move without explicit targetVisitOrder appends to end and handles null googlePlaceId
    oldStop.setGooglePlaceId(null);
    when(stopRepository.findMaxVisitOrderByDayId(day2.getId())).thenReturn(Optional.of(3));
    MoveStopRequest appendReq = new MoveStopRequest();
    appendReq.setTargetDayId(day2.getId());
    assertEquals(4, timelineService.moveStop(stopId, appendReq, "u1").getVisitOrder());

    UUID missingId = UUID.randomUUID();
    when(stopRepository.findById(missingId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.moveStop(missingId, appendReq, "u1"));

    MoveStopRequest missingDayReq = new MoveStopRequest();
    missingDayReq.setTargetDayId(missingId);
    when(dayRepository.findById(missingId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.moveStop(stopId, missingDayReq, "u1"));
    verify(accessGuard, times(2)).verifyEditPermission(itinerary.getId(), "u1");
  }

  @Test
  void reorderStops_usesOneBatchGrpcCallAndRejectsMismatchedIds() {
    TripStop s1 = new TripStop();
    s1.setId(UUID.randomUUID());
    s1.setGooglePlaceId("ChIJ-A");
    s1.setVisitOrder(1);
    TripStop s2 = new TripStop();
    s2.setId(UUID.randomUUID());
    s2.setGooglePlaceId("ChIJ-B");
    s2.setVisitOrder(2);
    TripStop s3 = new TripStop();
    s3.setId(UUID.randomUUID());
    s3.setGooglePlaceId("");
    s3.setVisitOrder(3);

    when(dayRepository.findById(day1.getId())).thenReturn(Optional.of(day1));
    when(stopRepository.findByItineraryDayIdOrderByVisitOrderAsc(day1.getId()))
        .thenReturn(List.of(s1, s2, s3));
    when(stopRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    when(locationGrpcClient.fetchPlaces(List.of("ChIJ-A", "ChIJ-B")))
        .thenReturn(Collections.emptyMap());

    ReorderStopsRequest validReq = new ReorderStopsRequest();
    validReq.setStopIds(List.of(s2.getId(), s1.getId(), s3.getId()));

    List<TripStopResponse> result = timelineService.reorderStops(day1.getId(), validReq, "u1");
    assertEquals(1, s2.getVisitOrder());
    assertEquals(2, s1.getVisitOrder());
    assertEquals(3, s3.getVisitOrder());
    assertEquals(s2.getId(), result.get(0).getId());
    verify(locationGrpcClient).fetchPlaces(List.of("ChIJ-A", "ChIJ-B"));
    verify(accessGuard).verifyEditPermission(itinerary.getId(), "u1");

    ReorderStopsRequest badReq = new ReorderStopsRequest();
    badReq.setStopIds(List.of(s1.getId()));
    assertThrows(InvalidRequestException.class,
        () -> timelineService.reorderStops(day1.getId(), badReq, "u1"));

    UUID missingDayId = UUID.randomUUID();
    when(dayRepository.findById(missingDayId)).thenReturn(Optional.empty());
    assertThrows(ItineraryNotFoundException.class,
        () -> timelineService.reorderStops(missingDayId, validReq, "u1"));
  }

  @Test
  void swapDays_usesIntermediateNegativeOffsetToAvoidUniqueConstraintCollision() {
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(itinerary.getId()))
        .thenReturn(List.of(day1, day2));

    SwapDaysRequest req = new SwapDaysRequest();
    req.setDayA(1);
    req.setDayB(2);

    timelineService.swapDays(itinerary.getId(), req, "u1");

    assertEquals(2, day1.getDayNumber());
    assertEquals(1, day2.getDayNumber());
    // day1 is flushed twice (parked, then moved into day2's old number) and day2 once in between
    verify(dayRepository, times(2)).saveAndFlush(day1);
    verify(dayRepository).saveAndFlush(day2);
    verify(accessGuard, atLeastOnce()).verifyEditPermission(itinerary.getId(), "u1");

    SwapDaysRequest sameReq = new SwapDaysRequest();
    sameReq.setDayA(1);
    sameReq.setDayB(1);
    timelineService.swapDays(itinerary.getId(), sameReq, "u1");
    verify(dayRepository, never()).save(any());
  }

  @Test
  void swapDays_throwsWhenDayMissing() {
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(itinerary.getId()))
        .thenReturn(List.of(day1));

    SwapDaysRequest req = new SwapDaysRequest();
    req.setDayA(1);
    req.setDayB(99);

    assertThrows(InvalidRequestException.class,
        () -> timelineService.swapDays(itinerary.getId(), req, "u1"));
    verifyNoInteractions(locationGrpcClient);
  }
}
