package com.travelbuddy.itineraryservice.service;

import com.travelbuddy.itineraryservice.directory.UserDirectory;
import com.travelbuddy.itineraryservice.dto.BatchUpdateDayRequest;
import com.travelbuddy.itineraryservice.dto.BatchUpdateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.BatchUpdateStopRequest;
import com.travelbuddy.itineraryservice.dto.CreateItineraryRequest;
import com.travelbuddy.itineraryservice.dto.ItineraryDetailResponse;
import com.travelbuddy.itineraryservice.dto.UpdateItineraryRequest;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.InvalidRequestException;
import com.travelbuddy.itineraryservice.grpc.LocationGrpcClient;
import com.travelbuddy.itineraryservice.mapper.ItineraryMapper;
import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryDay;
import com.travelbuddy.itineraryservice.model.ItineraryMember;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.model.TripStop;
import com.travelbuddy.itineraryservice.repository.ItineraryDayRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryInvitationRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryMemberRepository;
import com.travelbuddy.itineraryservice.repository.ItineraryRepository;
import com.travelbuddy.itineraryservice.repository.SuggestionRepository;
import com.travelbuddy.itineraryservice.repository.TripStopRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ItineraryService} including Prove-It IDOR guard on
 * {@code batchUpdateItinerary}, 1-based visitOrder normalization, and N+1 gRPC guard.
 */
@ExtendWith(MockitoExtension.class)
class ItineraryServiceTest {

  @Mock private ItineraryRepository itineraryRepository;
  @Mock private ItineraryMemberRepository memberRepository;
  @Mock private ItineraryInvitationRepository invitationRepository;
  @Mock private SuggestionRepository suggestionRepository;
  @Mock private ItineraryDayRepository dayRepository;
  @Mock private TripStopRepository stopRepository;
  @Mock private AccessGuard accessGuard;
  @Mock private LocationGrpcClient locationGrpcClient;
  @Mock private UserDirectory userDirectory;

  private ItineraryService itineraryService;
  private Itinerary tripA;
  private Itinerary tripB;

  @BeforeEach
  void setUp() {
    itineraryService = new ItineraryService(
        itineraryRepository, memberRepository, invitationRepository, suggestionRepository,
        dayRepository, stopRepository, new ItineraryMapper(), accessGuard, locationGrpcClient, userDirectory);

    tripA = new Itinerary();
    tripA.setId(UUID.randomUUID());
    tripA.setTitle("Kyoto");
    tripA.setTimezone("Asia/Tokyo");
    tripA.setStatus(ItineraryStatus.DRAFT);

    tripB = new Itinerary();
    tripB.setId(UUID.randomUUID());
    tripB.setTitle("Paris");
  }

  @Test
  void createListUpdateAndDeleteItinerary_enforceMembershipAndCascade() {
    when(itineraryRepository.save(any(Itinerary.class))).thenAnswer(inv -> {
      Itinerary i = inv.getArgument(0);
      i.setId(tripA.getId());
      return i;
    });

    CreateItineraryRequest createReq = new CreateItineraryRequest("Kyoto", "Asia/Tokyo");
    assertEquals("Kyoto", itineraryService.createItinerary(createReq, "owner-1").getTitle());
    ArgumentCaptor<ItineraryMember> savedMember = ArgumentCaptor.forClass(ItineraryMember.class);
    verify(memberRepository).save(savedMember.capture());
    assertEquals(tripA.getId(), savedMember.getValue().getItinerary().getId());
    assertEquals("owner-1", savedMember.getValue().getUserId());
    assertEquals(MemberRole.OWNER, savedMember.getValue().getRole());

    ItineraryMember member = new ItineraryMember();
    member.setItinerary(tripA);
    member.setRole(MemberRole.OWNER);
    when(memberRepository.findByUserIdWithItinerary("owner-1")).thenReturn(List.of(member));
    assertEquals(1, itineraryService.listItineraries("owner-1").size());

    when(accessGuard.findItinerary(tripA.getId())).thenReturn(tripA);
    UpdateItineraryRequest updateReq = new UpdateItineraryRequest();
    updateReq.setTitle("Kyoto Autumn");
    updateReq.setTimezone("UTC");
    updateReq.setStatus(ItineraryStatus.UPCOMING);
    var updated = itineraryService.updateItinerary(tripA.getId(), updateReq, "owner-1");
    assertEquals("Kyoto Autumn", updated.getTitle());
    assertEquals("UTC", updated.getTimezone());
    assertEquals(ItineraryStatus.UPCOMING, updated.getStatus());

    var preserved = itineraryService.updateItinerary(tripA.getId(), new UpdateItineraryRequest(), "owner-1");
    assertEquals("Kyoto Autumn", preserved.getTitle());
    assertEquals("UTC", preserved.getTimezone());
    assertEquals(ItineraryStatus.UPCOMING, preserved.getStatus());
    verify(accessGuard, times(2)).verifyEditPermission(tripA.getId(), "owner-1");

    ItineraryDay deleteDay = new ItineraryDay();
    deleteDay.setId(UUID.randomUUID());
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId())).thenReturn(List.of(deleteDay));
    itineraryService.deleteItinerary(tripA.getId(), "owner-1");
    verify(accessGuard).verifyOwnership(tripA.getId(), "owner-1");
    verify(stopRepository).deleteByDayIds(List.of(deleteDay.getId()));
    verify(dayRepository).deleteByItineraryId(tripA.getId());
    verify(invitationRepository).deleteByItineraryId(tripA.getId());
    verify(memberRepository).deleteByItineraryId(tripA.getId());
    verify(itineraryRepository).delete(tripA);
  }

  @Test
  void getItineraryDetail_batchesStopsAndCallsLocationGrpcOnce() {
    ItineraryDay day1 = new ItineraryDay();
    day1.setId(UUID.randomUUID());
    day1.setItinerary(tripA);
    day1.setDayNumber(1);

    TripStop s1 = new TripStop();
    s1.setId(UUID.randomUUID());
    s1.setItineraryDay(day1);
    s1.setGooglePlaceId("ChIJ-1");
    s1.setVisitOrder(1);
    TripStop s2 = new TripStop();
    s2.setId(UUID.randomUUID());
    s2.setItineraryDay(day1);
    s2.setGooglePlaceId("ChIJ-1"); // Duplicate placeId should be deduplicated
    s2.setVisitOrder(2);
    TripStop s3 = new TripStop();
    s3.setId(UUID.randomUUID());
    s3.setItineraryDay(day1);
    s3.setGooglePlaceId("");
    s3.setVisitOrder(3);

    when(accessGuard.findItinerary(tripA.getId())).thenReturn(tripA);
    when(memberRepository.findByItineraryId(tripA.getId())).thenReturn(List.of());
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId())).thenReturn(List.of(day1));
    when(stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(List.of(day1.getId())))
        .thenReturn(List.of(s1, s2, s3));
    when(locationGrpcClient.fetchPlaces(List.of("ChIJ-1"))).thenReturn(Map.of(
        "ChIJ-1", com.travelbuddy.location.grpc.PlaceInfo.newBuilder()
            .setGooglePlaceId("ChIJ-1")
            .setName("Fushimi Inari")
            .setFormattedAddress("Kyoto")
            .setLatitude(34.96)
            .setLongitude(135.77)
            .setPhotoReference("photo-ref-1")
            .build()
    ));

    ItineraryDetailResponse detail = itineraryService.getItineraryDetail(tripA.getId(), "owner-1");

    assertEquals(1, detail.getDays().size());
    assertEquals("Fushimi Inari", detail.getDays().get(0).getStops().get(0).getLocationName());
    verify(locationGrpcClient, times(1)).fetchPlaces(List.of("ChIJ-1"));

    // Empty days path skips stopRepository IN query
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId())).thenReturn(List.of());
    when(locationGrpcClient.fetchPlaces(List.of())).thenReturn(Collections.emptyMap());
    assertEquals(0, itineraryService.getItineraryDetail(tripA.getId(), "owner-1").getDays().size());
  }

  @Test
  void batchUpdateItinerary_rejectsCrossTripStopIdorHijack() {
    ItineraryDay dayInA = new ItineraryDay();
    dayInA.setId(UUID.randomUUID());
    dayInA.setItinerary(tripA);
    dayInA.setDayNumber(1);

    ItineraryDay foreignDayInB = new ItineraryDay();
    foreignDayInB.setId(UUID.randomUUID());
    foreignDayInB.setItinerary(tripB);
    foreignDayInB.setDayNumber(1);

    UUID foreignStopId = UUID.randomUUID();
    TripStop foreignStop = new TripStop();
    foreignStop.setId(foreignStopId);
    foreignStop.setItineraryDay(foreignDayInB);
    foreignStop.setGooglePlaceId("ChIJ-paris");

    when(accessGuard.findItinerary(tripA.getId())).thenReturn(tripA);
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId())).thenReturn(List.of(dayInA));
    when(dayRepository.save(any(ItineraryDay.class))).thenAnswer(inv -> inv.getArgument(0));
    when(stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(List.of(dayInA.getId()))).thenReturn(List.of());
    when(stopRepository.findById(foreignStopId)).thenReturn(Optional.of(foreignStop));

    BatchUpdateStopRequest stopReq = new BatchUpdateStopRequest();
    stopReq.setId(foreignStopId.toString());
    stopReq.setGooglePlaceId("ChIJ-paris");
    stopReq.setStopType(StopType.ATTRACTION);

    BatchUpdateDayRequest dayReq = new BatchUpdateDayRequest();
    dayReq.setId(dayInA.getId().toString());
    dayReq.setDayNumber(1);
    dayReq.setStops(List.of(stopReq));

    BatchUpdateItineraryRequest request = new BatchUpdateItineraryRequest();
    request.setDays(List.of(dayReq));

    assertThrows(AccessDeniedException.class,
        () -> itineraryService.batchUpdateItinerary(tripA.getId(), request, "editor-A"));
    verify(accessGuard).verifyEditPermission(tripA.getId(), "editor-A");
    verify(stopRepository, never()).saveAll(any());
  }

  @Test
  void batchUpdateItinerary_reconcilesDaysDeletesOmittedAndUsesOneBasedVisitOrder() {
    ItineraryDay keptDay = new ItineraryDay();
    keptDay.setId(UUID.randomUUID());
    keptDay.setItinerary(tripA);
    keptDay.setDayNumber(1);

    ItineraryDay omittedDay = new ItineraryDay();
    omittedDay.setId(UUID.randomUUID());
    omittedDay.setItinerary(tripA);
    omittedDay.setDayNumber(2);

    TripStop keptStop = new TripStop();
    keptStop.setId(UUID.randomUUID());
    keptStop.setItineraryDay(keptDay);
    keptStop.setGooglePlaceId("ChIJ-keep");

    TripStop omittedStop = new TripStop();
    omittedStop.setId(UUID.randomUUID());
    omittedStop.setItineraryDay(keptDay);
    omittedStop.setGooglePlaceId("ChIJ-drop");

    when(accessGuard.findItinerary(tripA.getId())).thenReturn(tripA);
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId()))
        .thenReturn(List.of(keptDay, omittedDay), List.of(keptDay));
    when(dayRepository.save(any(ItineraryDay.class))).thenAnswer(inv -> inv.getArgument(0));
    when(stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(List.of(keptDay.getId(), omittedDay.getId())))
        .thenReturn(List.of(keptStop, omittedStop));
    when(stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(List.of(keptDay.getId())))
        .thenReturn(List.of(keptStop));
    when(stopRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    when(locationGrpcClient.fetchPlaces(any())).thenReturn(Collections.emptyMap());

    BatchUpdateStopRequest s1 = new BatchUpdateStopRequest();
    s1.setId(keptStop.getId().toString());
    s1.setGooglePlaceId("ChIJ-keep");
    s1.setStopType(StopType.ATTRACTION);
    s1.setUserNotes("Arrive early");
    s1.setArrivalTime(LocalTime.of(8, 30));
    s1.setDepartureTime(LocalTime.of(10, 0));
    s1.setEstimatedCost(new BigDecimal("18.50"));

    BatchUpdateStopRequest s2 = new BatchUpdateStopRequest();
    s2.setId("ai-temp-1");
    s2.setGooglePlaceId("ChIJ-new");
    s2.setStopType(StopType.LODGING);
    s2.setUserNotes("Check-in");
    s2.setArrivalTime(LocalTime.of(15, 0));
    s2.setDepartureTime(LocalTime.of(16, 0));
    s2.setEstimatedCost(new BigDecimal("120.00"));

    BatchUpdateDayRequest d1 = new BatchUpdateDayRequest();
    d1.setId(keptDay.getId().toString());
    d1.setDayNumber(1);
    d1.setStops(List.of(s1, s2));

    BatchUpdateDayRequest d2New = new BatchUpdateDayRequest();
    d2New.setId("ai-new-day");
    d2New.setDayNumber(2);
    d2New.setStops(List.of());

    BatchUpdateItineraryRequest request = new BatchUpdateItineraryRequest();
    request.setDays(List.of(d1, d2New));

    ItineraryDetailResponse result = itineraryService.batchUpdateItinerary(tripA.getId(), request, "owner-1");

    assertNotNull(result);
    verify(accessGuard).verifyEditPermission(tripA.getId(), "owner-1");
    verify(dayRepository).saveAndFlush(keptDay);
    verify(dayRepository).deleteAll(List.of(omittedDay));
    verify(stopRepository).deleteAll(List.of(omittedStop));

    ArgumentCaptor<ItineraryDay> savedDays = ArgumentCaptor.forClass(ItineraryDay.class);
    verify(dayRepository, times(2)).save(savedDays.capture());
    assertEquals(1, savedDays.getAllValues().get(0).getDayNumber());
    assertEquals(tripA, savedDays.getAllValues().get(1).getItinerary());
    assertEquals(2, savedDays.getAllValues().get(1).getDayNumber());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<TripStop>> savedStops = ArgumentCaptor.forClass(List.class);
    verify(stopRepository).saveAll(savedStops.capture());
    assertEquals(2, savedStops.getValue().size());
    TripStop first = savedStops.getValue().get(0);
    assertEquals(1, first.getVisitOrder());
    assertEquals("ChIJ-keep", first.getGooglePlaceId());
    assertEquals(StopType.ATTRACTION, first.getStopType());
    assertEquals("Arrive early", first.getUserNotes());
    assertEquals(LocalTime.of(8, 30), first.getArrivalTime());
    assertEquals(LocalTime.of(10, 0), first.getDepartureTime());
    assertEquals(new BigDecimal("18.50"), first.getEstimatedCost());
    TripStop second = savedStops.getValue().get(1);
    assertEquals(2, second.getVisitOrder());
    assertEquals("ChIJ-new", second.getGooglePlaceId());
    assertEquals(StopType.LODGING, second.getStopType());
  }

  @Test
  void batchUpdateItinerary_allowsSameTripMoveAndRejectsBlankPlaceId() {
    ItineraryDay day1 = new ItineraryDay();
    day1.setId(UUID.randomUUID());
    day1.setItinerary(tripA);
    day1.setDayNumber(1);

    ItineraryDay day2 = new ItineraryDay();
    day2.setId(UUID.randomUUID());
    day2.setItinerary(tripA);
    day2.setDayNumber(2);

    TripStop movedWithinA = new TripStop();
    movedWithinA.setId(UUID.randomUUID());
    movedWithinA.setItineraryDay(day2);
    movedWithinA.setGooglePlaceId("ChIJ-move");

    when(accessGuard.findItinerary(tripA.getId())).thenReturn(tripA);
    when(dayRepository.findByItineraryIdOrderByDayNumberAsc(tripA.getId()))
        .thenReturn(List.of(day1, day2));
    when(dayRepository.save(any(ItineraryDay.class))).thenAnswer(inv -> inv.getArgument(0));
    when(stopRepository.findByItineraryDayIdInOrderByVisitOrderAsc(List.of(day1.getId(), day2.getId())))
        .thenReturn(List.of(movedWithinA));
    when(stopRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    when(locationGrpcClient.fetchPlaces(any())).thenReturn(Collections.emptyMap());

    BatchUpdateStopRequest validMove = new BatchUpdateStopRequest();
    validMove.setId(movedWithinA.getId().toString());
    validMove.setGooglePlaceId("ChIJ-move");
    validMove.setStopType(StopType.ATTRACTION);

    BatchUpdateDayRequest d1 = new BatchUpdateDayRequest();
    d1.setId(day1.getId().toString());
    d1.setDayNumber(null); // Falls back to index + 1
    d1.setStops(List.of(validMove));

    BatchUpdateItineraryRequest req = new BatchUpdateItineraryRequest();
    req.setDays(List.of(d1));

    itineraryService.batchUpdateItinerary(tripA.getId(), req, "owner-1");
    assertEquals(day1, movedWithinA.getItineraryDay());
    // Same-trip moves hit the preloaded map instead of issuing an N+1 findById query.
    verify(stopRepository, never()).findById(movedWithinA.getId());

    BatchUpdateStopRequest blankPlace = new BatchUpdateStopRequest();
    blankPlace.setId("new-1");
    blankPlace.setGooglePlaceId("  ");
    d1.setStops(List.of(blankPlace));
    assertThrows(InvalidRequestException.class,
        () -> itineraryService.batchUpdateItinerary(tripA.getId(), req, "owner-1"));
  }
}
