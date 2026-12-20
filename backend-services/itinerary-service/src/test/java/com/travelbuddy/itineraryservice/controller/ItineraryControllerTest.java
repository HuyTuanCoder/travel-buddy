package com.travelbuddy.itineraryservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelbuddy.itineraryservice.dto.ItineraryDetailResponse;
import com.travelbuddy.itineraryservice.dto.ItineraryResponse;
import com.travelbuddy.itineraryservice.dto.ItinerarySummaryResponse;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.DaysHaveStopsException;
import com.travelbuddy.itineraryservice.exception.GlobalExceptionHandler;
import com.travelbuddy.itineraryservice.exception.ItineraryNotFoundException;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.model.MemberRole;
import com.travelbuddy.itineraryservice.service.ItineraryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Trip endpoints over HTTP: status codes, validation and error mapping, with the service mocked. */
@WebMvcTest(ItineraryController.class)
@Import(GlobalExceptionHandler.class)
class ItineraryControllerTest {

  private static final UUID TRIP = UUID.randomUUID();
  private static final String USER = "u1";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ItineraryService service;

  private static ItineraryResponse trip() {
    ItineraryResponse response = new ItineraryResponse();
    response.setId(TRIP);
    response.setTitle("Kyoto");
    response.setStatus(ItineraryStatus.DRAFT);
    return response;
  }

  @Test
  void createsATripAndAnswers201() throws Exception {
    when(service.createItinerary(any(), eq(USER))).thenReturn(trip());

    mockMvc.perform(post("/itineraries").header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"Kyoto\",\"timezone\":\"Asia/Tokyo\",\"startDate\":\"2027-04-01\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(TRIP.toString()))
        .andExpect(jsonPath("$.status").value("DRAFT"));

    verify(service).createItinerary(argThat(r -> "Kyoto".equals(r.getTitle())
        && "Asia/Tokyo".equals(r.getTimezone())
        && "2027-04-01".equals(String.valueOf(r.getStartDate()))), eq(USER));
  }

  @Test
  void rejectsAnInvalidNewTripBeforeTheServiceSeesIt() throws Exception {
    String[] bad = {
        "{\"timezone\":\"Asia/Tokyo\"}",
        "{\"title\":\" \",\"timezone\":\"Asia/Tokyo\"}",
        "{\"title\":\"" + "x".repeat(256) + "\",\"timezone\":\"Asia/Tokyo\"}",
        "{\"title\":\"Kyoto\"}",
        "{\"title\":\"Kyoto\",\"timezone\":\"Asia/Tokyo\",\"destinationName\":\"" + "x".repeat(256) + "\"}",
    };
    for (String body : bad) {
      mockMvc.perform(post("/itineraries").header("X-User-Id", USER)
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error").value("Validation Failed"));
    }
    verifyNoInteractions(service);
  }

  @Test
  void validationErrorsNameTheField() throws Exception {
    mockMvc.perform(post("/itineraries").header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Kyoto\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.timezone").value("Timezone is required"));
  }

  @Test
  void listsTheCallersTrips() throws Exception {
    ItinerarySummaryResponse summary = new ItinerarySummaryResponse();
    summary.setId(TRIP);
    summary.setTitle("Kyoto");
    summary.setRole(MemberRole.OWNER);
    when(service.listItineraries(USER)).thenReturn(List.of(summary));

    mockMvc.perform(get("/itineraries").header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].title").value("Kyoto"))
        .andExpect(jsonPath("$[0].role").value("OWNER"));
  }

  @Test
  void returnsTripDetail() throws Exception {
    ItineraryDetailResponse detail = new ItineraryDetailResponse();
    detail.setId(TRIP);
    detail.setTitle("Kyoto");
    when(service.getItineraryDetail(TRIP, USER)).thenReturn(detail);

    mockMvc.perform(get("/itineraries/{id}", TRIP).header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("Kyoto"));
  }

  @Test
  void updatesATrip() throws Exception {
    when(service.updateItinerary(eq(TRIP), any(), eq(USER))).thenReturn(trip());

    mockMvc.perform(put("/itineraries/{id}", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Kyoto\",\"status\":\"UPCOMING\"}"))
        .andExpect(status().isOk());

    verify(service).updateItinerary(eq(TRIP),
        argThat(r -> r.getStatus() == ItineraryStatus.UPCOMING), eq(USER));
  }

  @Test
  void refusesAnEmptyTitleOnUpdate() throws Exception {
    mockMvc.perform(put("/itineraries/{id}", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"\"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }

  @Test
  void shorteningATripThatDropsStopsAnswers409WithTheDays() throws Exception {
    when(service.updateItinerary(eq(TRIP), any(), eq(USER))).thenThrow(new DaysHaveStopsException(List.of(4, 5)));

    mockMvc.perform(put("/itineraries/{id}", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"endDate\":\"2027-04-03\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.daysWithStops[0]").value(4))
        .andExpect(jsonPath("$.daysWithStops[1]").value(5));
  }

  @Test
  void archivesAndRequiresTheFlag() throws Exception {
    mockMvc.perform(put("/itineraries/{id}/archive", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"archived\":true}"))
        .andExpect(status().isNoContent());
    verify(service).setArchived(TRIP, USER, true);

    mockMvc.perform(put("/itineraries/{id}/archive", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.archived").value("archived is required"));
  }

  @Test
  void reportsTheCallersMembershipRole() throws Exception {
    when(service.membershipRole(TRIP, USER)).thenReturn(MemberRole.EDITOR);

    mockMvc.perform(get("/itineraries/{id}/membership", TRIP).header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("EDITOR"));
  }

  @Test
  void batchUpdateNeedsADaysList() throws Exception {
    when(service.batchUpdateItinerary(eq(TRIP), any(), eq(USER))).thenReturn(new ItineraryDetailResponse());

    mockMvc.perform(post("/itineraries/{id}/batch-update", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"days\":[]}"))
        .andExpect(status().isOk());
    mockMvc.perform(post("/itineraries/{id}/batch-update", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void deletesATrip() throws Exception {
    mockMvc.perform(delete("/itineraries/{id}", TRIP).header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(service).deleteItinerary(TRIP, USER);
  }

  @Test
  void mapsServiceErrorsToStatusCodes() throws Exception {
    when(service.getItineraryDetail(TRIP, "stranger")).thenThrow(new AccessDeniedException("Not a member"));
    when(service.getItineraryDetail(TRIP, "late")).thenThrow(new ItineraryNotFoundException("Itinerary not found"));
    when(service.getItineraryDetail(TRIP, "boom")).thenThrow(new IllegalStateException("db password is hunter2"));

    mockMvc.perform(get("/itineraries/{id}", TRIP).header("X-User-Id", "stranger"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.message").value("Not a member"));
    mockMvc.perform(get("/itineraries/{id}", TRIP).header("X-User-Id", "late"))
        .andExpect(status().isNotFound());
    // An unexpected error is a 500 with a generic message: internal details never reach the client
    mockMvc.perform(get("/itineraries/{id}", TRIP).header("X-User-Id", "boom"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
  }

  // ---- Client mistakes are 400s, not 500s ----

  @Test
  void aMissingUserHeaderIsABadRequest() throws Exception {
    mockMvc.perform(get("/itineraries"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Bad Request"));
    verifyNoInteractions(service);
  }

  @Test
  void aMalformedBodyIsABadRequest() throws Exception {
    mockMvc.perform(post("/itineraries").header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Request body is missing or malformed"));
    mockMvc.perform(put("/itineraries/{id}", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"PARTYING\"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }

  @Test
  void anIdThatIsNotAUuidIsABadRequest() throws Exception {
    mockMvc.perform(get("/itineraries/{id}", "not-a-uuid").header("X-User-Id", USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid value for 'id'"));
    verifyNoInteractions(service);
  }

  @Test
  void aWrongMethodOrContentTypeKeepsItsOwnStatus() throws Exception {
    mockMvc.perform(put("/itineraries").header("X-User-Id", USER))
        .andExpect(status().isMethodNotAllowed());
    mockMvc.perform(post("/itineraries").header("X-User-Id", USER)
            .contentType(MediaType.TEXT_PLAIN).content("Kyoto"))
        .andExpect(status().isUnsupportedMediaType());
    verifyNoInteractions(service);
  }
}
