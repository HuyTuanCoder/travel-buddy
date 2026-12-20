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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.exception.GlobalExceptionHandler;
import com.travelbuddy.itineraryservice.exception.OutdatedSuggestionException;
import com.travelbuddy.itineraryservice.model.SuggestionKind;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import com.travelbuddy.itineraryservice.service.SuggestionReviewService;
import com.travelbuddy.itineraryservice.service.SuggestionService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Suggestion endpoints over HTTP (author side and reviewer side), with the services mocked. */
@WebMvcTest(SuggestionController.class)
@Import(GlobalExceptionHandler.class)
class SuggestionControllerTest {

  private static final UUID TRIP = UUID.randomUUID();
  private static final UUID SUGGESTION = UUID.randomUUID();
  private static final String USER = "u1";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private SuggestionService suggestions;
  @MockitoBean private SuggestionReviewService reviews;

  private static SuggestionResponse suggestion(SuggestionStatus status) {
    SuggestionResponse response = new SuggestionResponse();
    response.setId(SUGGESTION);
    response.setStatus(status);
    response.setMine(true);
    return response;
  }

  @Test
  void listsSuggestions() throws Exception {
    when(suggestions.list(TRIP, USER)).thenReturn(List.of(suggestion(SuggestionStatus.PENDING)));

    mockMvc.perform(get("/itineraries/{id}/suggestions", TRIP).header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("PENDING"))
        .andExpect(jsonPath("$[0].mine").value(true));
  }

  @Test
  void savesADraftSuggestionWithItsJsonContent() throws Exception {
    when(suggestions.upsert(eq(TRIP), any(), eq(USER))).thenReturn(suggestion(SuggestionStatus.UNSENT));

    mockMvc.perform(post("/itineraries/{id}/suggestions", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"kind\":\"NEW_STOP\",\"content\":{\"googlePlaceId\":\"p1\",\"dayNumber\":2}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UNSENT"));

    verify(suggestions).upsert(eq(TRIP), argThat(r -> r.getKind() == SuggestionKind.NEW_STOP
        && "p1".equals(r.getContent().get("googlePlaceId").asText())), eq(USER));
  }

  @Test
  void aSuggestionNeedsAKindAndContent() throws Exception {
    mockMvc.perform(post("/itineraries/{id}/suggestions", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"content\":{}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.kind").value("kind is required"));
    mockMvc.perform(post("/itineraries/{id}/suggestions", TRIP).header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"NEW_DAY\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.content").value("content is required"));
    verifyNoInteractions(suggestions);
  }

  @Test
  void sendsAndDiscardsUnsentSuggestions() throws Exception {
    when(suggestions.send(TRIP, USER)).thenReturn(List.of(suggestion(SuggestionStatus.PENDING)));

    mockMvc.perform(post("/itineraries/{id}/suggestions/send", TRIP).header("X-User-Id", USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1));
    mockMvc.perform(delete("/itineraries/{id}/suggestions/unsent", TRIP).header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(suggestions).discardAllUnsent(TRIP, USER);
  }

  @Test
  void withdrawsAndDeletesOneSuggestion() throws Exception {
    when(suggestions.withdraw(SUGGESTION, USER)).thenReturn(suggestion(SuggestionStatus.UNSENT));

    mockMvc.perform(post("/itineraries/suggestions/{id}/withdraw", SUGGESTION).header("X-User-Id", USER))
        .andExpect(status().isOk());
    mockMvc.perform(delete("/itineraries/suggestions/{id}", SUGGESTION).header("X-User-Id", USER))
        .andExpect(status().isNoContent());
    verify(suggestions).delete(SUGGESTION, USER);
  }

  @Test
  void acceptsAndRejects() throws Exception {
    when(reviews.accept(SUGGESTION, "owner")).thenReturn(suggestion(SuggestionStatus.ACCEPTED));
    when(reviews.reject(SUGGESTION, "owner")).thenReturn(suggestion(SuggestionStatus.REJECTED));

    mockMvc.perform(post("/itineraries/suggestions/{id}/accept", SUGGESTION).header("X-User-Id", "owner"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACCEPTED"));
    mockMvc.perform(post("/itineraries/suggestions/{id}/reject", SUGGESTION).header("X-User-Id", "owner"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REJECTED"));
  }

  @Test
  void acceptingAnOutdatedSuggestionIsAConflict() throws Exception {
    when(reviews.accept(SUGGESTION, "owner"))
        .thenThrow(new OutdatedSuggestionException("The stop changed after this suggestion was written"));

    mockMvc.perform(post("/itineraries/suggestions/{id}/accept", SUGGESTION).header("X-User-Id", "owner"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("The stop changed after this suggestion was written"));
  }
}
