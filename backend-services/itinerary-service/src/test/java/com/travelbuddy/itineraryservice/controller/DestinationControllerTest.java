package com.travelbuddy.itineraryservice.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelbuddy.itineraryservice.dto.DestinationResponse;
import com.travelbuddy.itineraryservice.exception.GlobalExceptionHandler;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import com.travelbuddy.itineraryservice.service.DestinationService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The world-map endpoint over HTTP, with the service mocked. */
@WebMvcTest(DestinationController.class)
@Import(GlobalExceptionHandler.class)
class DestinationControllerTest {

  @Autowired private MockMvc mockMvc;
  @MockitoBean private DestinationService service;

  @Test
  void listsPlacesWithTheirTripsAndIsoDates() throws Exception {
    UUID trip = UUID.randomUUID();
    when(service.listDestinations("u1")).thenReturn(List.of(new DestinationResponse(
        "p1", "Kyoto", "Japan", 35.0, 135.7,
        List.of(new DestinationResponse.Trip(trip, "Spring", ItineraryStatus.UPCOMING,
            LocalDate.parse("2027-04-01"), LocalDate.parse("2027-04-05"))))));

    mockMvc.perform(get("/itineraries/destinations").header("X-User-Id", "u1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("Kyoto"))
        .andExpect(jsonPath("$[0].trips[0].id").value(trip.toString()))
        .andExpect(jsonPath("$[0].trips[0].startDate").value("2027-04-01"));
  }
}
