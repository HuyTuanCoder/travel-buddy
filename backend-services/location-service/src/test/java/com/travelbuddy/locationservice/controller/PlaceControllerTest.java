package com.travelbuddy.locationservice.controller;

import com.travelbuddy.locationservice.exception.GooglePlacesApiException;
import com.travelbuddy.locationservice.mapper.PlaceMapper;
import com.travelbuddy.locationservice.model.Place;
import com.travelbuddy.locationservice.service.PlaceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-layer component tests for {@link PlaceController} using {@link MockMvc}.
 */
@WebMvcTest(PlaceController.class)
@Import(PlaceMapper.class)
class PlaceControllerTest {

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private PlaceService placeService;

  @Test
  void addPlace_rejectsBlankGooglePlaceIdWithBadRequest() throws Exception {
    mockMvc.perform(post("/locations")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"googlePlaceId\":\"   \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Validation Failed"));

    verifyNoInteractions(placeService);
  }

  @Test
  void addPlace_returnsHydratedPlaceOnValidRequest() throws Exception {
    Place place = new Place();
    place.setId(UUID.randomUUID());
    place.setGooglePlaceId("ChIJ-valid");
    place.setName("Louvre Museum");
    place.setFormattedAddress("Paris");
    place.setLatitude(48.8606);
    place.setLongitude(2.3376);
    when(placeService.addPlace("ChIJ-valid")).thenReturn(place);

    mockMvc.perform(post("/locations")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"googlePlaceId\":\"ChIJ-valid\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Louvre Museum"));
  }

  @Test
  void getPlace_returnsNotFoundWhenMissingFromCache() throws Exception {
    when(placeService.getPlace("ChIJ-unknown")).thenReturn(Optional.empty());

    mockMvc.perform(get("/locations/ChIJ-unknown"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("Not Found"));
  }

  @Test
  void addPlace_answers502WhenGooglePlacesFails() throws Exception {
    when(placeService.addPlace("ChIJ-down")).thenThrow(new GooglePlacesApiException("Google Places did not answer"));

    mockMvc.perform(post("/locations")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"googlePlaceId\":\"ChIJ-down\"}"))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.message").value("Google Places did not answer"));
  }

  @Test
  void getPlace_hidesTheDetailsOfAnUnexpectedError() throws Exception {
    when(placeService.getPlace("ChIJ-boom")).thenThrow(new IllegalStateException("connection string with password"));

    mockMvc.perform(get("/locations/ChIJ-boom"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
  }

  @Test
  void addPlace_answers400ForAMalformedBody() throws Exception {
    mockMvc.perform(post("/locations")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"googlePlaceId\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Request body is missing or malformed"));

    verifyNoInteractions(placeService);
  }

  @Test
  void aWrongMethodKeepsItsOwnStatus() throws Exception {
    mockMvc.perform(get("/locations"))
        .andExpect(status().isMethodNotAllowed());
  }

  @Test
  void getPlace_returnsTheCachedPlace() throws Exception {
    Place place = new Place();
    place.setId(UUID.randomUUID());
    place.setGooglePlaceId("ChIJ-cached");
    place.setName("Fushimi Inari");
    when(placeService.getPlace("ChIJ-cached")).thenReturn(Optional.of(place));

    mockMvc.perform(get("/locations/ChIJ-cached"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Fushimi Inari"));
  }
}
