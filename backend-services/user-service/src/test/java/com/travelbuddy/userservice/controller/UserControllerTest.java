package com.travelbuddy.userservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelbuddy.userservice.dto.ProfileResponse;
import com.travelbuddy.userservice.exception.GlobalExceptionHandler;
import com.travelbuddy.userservice.exception.InvalidRequestException;
import com.travelbuddy.userservice.exception.ProfileNotFoundException;
import com.travelbuddy.userservice.service.UserProfileService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The HTTP contract: headers in, JSON out, status codes and error bodies. */
class UserControllerTest {

  private static final UUID ID = UUID.randomUUID();

  private UserProfileService service;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    service = mock(UserProfileService.class);
    mvc = MockMvcBuilders.standaloneSetup(new UserController(service))
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();
  }

  @Test
  void meReadsTheGatewayHeadersAndReturnsTheProfile() throws Exception {
    when(service.getOrCreateMe(ID.toString(), "nhu@example.com"))
        .thenReturn(new ProfileResponse(ID, "nhu", "nhu@example.com"));

    mvc.perform(get("/users/me").header("X-User-Id", ID.toString()).header("X-User-Email", "nhu@example.com"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(ID.toString()))
        .andExpect(jsonPath("$.displayName").value("nhu"))
        .andExpect(jsonPath("$.email").value("nhu@example.com"));
  }

  @Test
  void meWithoutAnEmailHeaderStillReachesTheService() throws Exception {
    when(service.getOrCreateMe(ID.toString(), "")).thenThrow(new InvalidRequestException("no email"));

    mvc.perform(get("/users/me").header("X-User-Id", ID.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Bad Request"));
  }

  @Test
  void renameRejectsABlankOrTooLongName() throws Exception {
    mvc.perform(put("/users/me").header("X-User-Id", ID.toString())
            .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"   \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Validation Failed"));

    mvc.perform(put("/users/me").header("X-User-Id", ID.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"displayName\":\"" + "x".repeat(61) + "\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void renameReturnsTheUpdatedProfile() throws Exception {
    when(service.updateDisplayName(ID.toString(), "Nhu Dinh"))
        .thenReturn(new ProfileResponse(ID, "Nhu Dinh", "nhu@example.com"));

    mvc.perform(put("/users/me").header("X-User-Id", ID.toString())
            .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"Nhu Dinh\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.displayName").value("Nhu Dinh"));
  }

  @Test
  void lookupAnswers404WithTheServiceMessageWhenNobodyMatches() throws Exception {
    when(service.lookupByEmail("nobody@example.com"))
        .thenThrow(new ProfileNotFoundException("No Travel Buddy account uses that email"));

    mvc.perform(get("/users/lookup").param("email", "nobody@example.com"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No Travel Buddy account uses that email"));
  }

  @Test
  void batchReturnsTheProfilesFoundAndRejectsMoreThan100Ids() throws Exception {
    when(service.batch(any())).thenReturn(List.of(new ProfileResponse(ID, "nhu", "nhu@example.com")));

    mvc.perform(post("/users/batch").contentType(MediaType.APPLICATION_JSON)
            .content("{\"ids\":[\"" + ID + "\"]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].displayName").value("nhu"));

    String tooMany = "{\"ids\":[" + "\"a\",".repeat(100) + "\"a\"]}";
    mvc.perform(post("/users/batch").contentType(MediaType.APPLICATION_JSON).content(tooMany))
        .andExpect(status().isBadRequest());

    mvc.perform(post("/users/batch").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aMissingUserHeaderOrEmailParamIsABadRequest() throws Exception {
    mvc.perform(get("/users/me"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Bad Request"));
    mvc.perform(get("/users/lookup"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aMalformedBodyIsABadRequest() throws Exception {
    mvc.perform(put("/users/me").header("X-User-Id", ID.toString())
            .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Request body is missing or malformed"));
  }

  @Test
  void anUnexpectedErrorIsA500WithoutDetails() throws Exception {
    when(service.lookupByEmail("boom@example.com")).thenThrow(new IllegalStateException("db password is hunter2"));

    mvc.perform(get("/users/lookup").param("email", "boom@example.com"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
  }

  @Test
  void lookupReturnsTheMatchingProfile() throws Exception {
    when(service.lookupByEmail("nhu@example.com")).thenReturn(new ProfileResponse(ID, "nhu", "nhu@example.com"));

    mvc.perform(get("/users/lookup").param("email", "nhu@example.com"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(ID.toString()));
  }
}
