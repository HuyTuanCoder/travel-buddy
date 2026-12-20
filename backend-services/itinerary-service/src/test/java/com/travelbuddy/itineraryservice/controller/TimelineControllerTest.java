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

import com.travelbuddy.itineraryservice.dto.ItineraryDayResponse;
import com.travelbuddy.itineraryservice.dto.TripStopResponse;
import com.travelbuddy.itineraryservice.exception.AccessDeniedException;
import com.travelbuddy.itineraryservice.exception.GlobalExceptionHandler;
import com.travelbuddy.itineraryservice.model.StopType;
import com.travelbuddy.itineraryservice.service.TimelineService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Day and stop endpoints over HTTP, with the service mocked. */
@WebMvcTest(TimelineController.class)
@Import(GlobalExceptionHandler.class)
class TimelineControllerTest {

  private static final UUID TRIP = UUID.randomUUID();
  private static final UUID DAY = UUID.randomUUID();
  private static final UUID STOP = UUID.randomUUID();
  private static final String USER = "u1";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private TimelineService service;

  private static TripStopResponse stop() {
    TripStopResponse response = new TripStopResponse();
    response.setId(STOP);
    return response;
  }

  @Test
  void addsADayAndAnswers201() throws Exception {
    ItineraryDayResponse day = new ItineraryDayResponse();
    day.setId(DAY);
    when(service.addDay(eq(TRIP), any(), eq(USER))).thenReturn(day);

    mockMvc.perform(post("/itineraries/{id}/days", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(DAY.toString()));
  }

  @Test
  void removesADay() throws Exception {
    mockMvc.perform(delete("/itineraries/days/{id}", DAY).header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(service).removeDay(DAY, USER);
  }

  @Test
  void addsAStopAndAnswers201() throws Exception {
    when(service.addStop(eq(DAY), any(), eq(USER))).thenReturn(stop());

    mockMvc.perform(post("/itineraries/days/{id}/stops", DAY).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"googlePlaceId\":\"p1\",\"stopType\":\"RESTAURANT\",\"arrivalTime\":\"12:30\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(STOP.toString()));

    verify(service).addStop(eq(DAY),
        argThat(r -> "p1".equals(r.getGooglePlaceId()) && r.getStopType() == StopType.RESTAURANT), eq(USER));
  }

  @Test
  void rejectsAStopWithoutAPlaceOrType() throws Exception {
    mockMvc.perform(post("/itineraries/days/{id}/stops", DAY).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"googlePlaceId\":\" \",\"stopType\":\"LODGING\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.googlePlaceId").value("Google Place ID is required"));
    mockMvc.perform(post("/itineraries/days/{id}/stops", DAY).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"googlePlaceId\":\"p1\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.stopType").value("Stop type is required"));
    verifyNoInteractions(service);
  }

  @Test
  void updatesAndRemovesAStop() throws Exception {
    when(service.updateStop(eq(STOP), any(), eq(USER))).thenReturn(stop());

    mockMvc.perform(put("/itineraries/stops/{id}", STOP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"userNotes\":\"Book ahead\"}"))
        .andExpect(status().isOk());
    mockMvc.perform(delete("/itineraries/stops/{id}", STOP).header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(service).removeStop(STOP, USER);
  }

  @Test
  void reordersStopsAndRefusesAnEmptyOrder() throws Exception {
    UUID other = UUID.randomUUID();
    when(service.reorderStops(eq(DAY), any(), eq(USER))).thenReturn(List.of(stop()));

    mockMvc.perform(put("/itineraries/days/{id}/stops/reorder", DAY).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"stopIds\":[\"" + other + "\",\"" + STOP + "\"]}"))
        .andExpect(status().isOk());
    verify(service).reorderStops(eq(DAY), argThat(r -> r.getStopIds().equals(List.of(other, STOP))), eq(USER));

    mockMvc.perform(put("/itineraries/days/{id}/stops/reorder", DAY).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"stopIds\":[]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.stopIds").value("Stop IDs list cannot be empty"));
  }

  @Test
  void movesAStopAndRequiresATargetDay() throws Exception {
    when(service.moveStop(eq(STOP), any(), eq(USER))).thenReturn(stop());

    mockMvc.perform(put("/itineraries/stops/{id}/move", STOP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"targetDayId\":\"" + DAY + "\",\"targetVisitOrder\":0}"))
        .andExpect(status().isOk());
    mockMvc.perform(put("/itineraries/stops/{id}/move", STOP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"targetVisitOrder\":0}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.targetDayId").value("targetDayId is required"));
  }

  @Test
  void swapsDaysAndRequiresBoth() throws Exception {
    mockMvc.perform(put("/itineraries/{id}/days/swap", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"dayA\":1,\"dayB\":3}"))
        .andExpect(status().isOk());
    verify(service).swapDays(eq(TRIP), argThat(r -> r.getDayA() == 1 && r.getDayB() == 3), eq(USER));

    mockMvc.perform(put("/itineraries/{id}/days/swap", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"dayA\":1}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aViewerCannotEditTheTimeline() throws Exception {
    when(service.addStop(eq(DAY), any(), eq("viewer"))).thenThrow(new AccessDeniedException("Viewers cannot edit"));

    mockMvc.perform(post("/itineraries/days/{id}/stops", DAY).header("X-User-Id", "viewer")
            .contentType(MediaType.APPLICATION_JSON).content("{\"googlePlaceId\":\"p1\",\"stopType\":\"ATTRACTION\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void anUnknownPathIsANotFound() throws Exception {
    mockMvc.perform(get("/itineraries/days/{id}/nothing-here", DAY).header("X-User-Id", USER))
        .andExpect(status().isNotFound());
    verifyNoInteractions(service);
  }
}
