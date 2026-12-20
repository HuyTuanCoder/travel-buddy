package com.travelbuddy.expenseservice.controller;

import com.travelbuddy.expenseservice.exception.InvalidRequestException;
import static org.mockito.ArgumentMatchers.any;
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

import com.travelbuddy.expenseservice.dto.ExpenseResponse;
import com.travelbuddy.expenseservice.dto.TripExpensesResponse;
import com.travelbuddy.expenseservice.exception.AccessDeniedException;
import com.travelbuddy.expenseservice.exception.GlobalExceptionHandler;
import com.travelbuddy.expenseservice.exception.NotFoundException;
import com.travelbuddy.expenseservice.exception.ServiceUnavailableException;
import com.travelbuddy.expenseservice.model.ExpenseCategory;
import com.travelbuddy.expenseservice.service.ExpenseService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Status codes, validation and the shape of the JSON, with the service mocked. */
@WebMvcTest(ExpenseController.class)
@Import(GlobalExceptionHandler.class)
class ExpenseControllerTest {

  private static final UUID TRIP = UUID.randomUUID();
  private static final UUID ITEM = UUID.randomUUID();
  private static final String VALID = "{\"description\":\"Ramen\",\"amount\":\"24.50\",\"currency\":\"USD\"}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ExpenseService service;

  private static ExpenseResponse sample() {
    return new ExpenseResponse(ITEM, TRIP, "Ramen", "24.50", "USD", ExpenseCategory.FOOD, null, "u1", "u1",
        Instant.parse("2026-04-05T10:00:00Z"), Instant.parse("2026-04-05T10:00:00Z"));
  }

  @Test
  void listsChargesAndTotalsAsStrings() throws Exception {
    when(service.list(TRIP, "u1")).thenReturn(new TripExpensesResponse(
        List.of(sample()), List.of(new TripExpensesResponse.CurrencyTotal("USD", "24.50")), 1));

    mockMvc.perform(get("/expenses/trips/{id}", TRIP).header("X-User-Id", "u1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(1))
        .andExpect(jsonPath("$.items[0].amount").value("24.50"))
        .andExpect(jsonPath("$.totals[0].currency").value("USD"))
        .andExpect(jsonPath("$.totals[0].amount").value("24.50"));
  }

  @Test
  void createsAndAnswers201() throws Exception {
    when(service.create(eq(TRIP), eq("u1"), any())).thenReturn(sample());

    mockMvc.perform(post("/expenses/trips/{id}/items", TRIP).header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON).content(VALID))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(ITEM.toString()));
  }

  @Test
  void refusesARequestWithoutAUserHeader() throws Exception {
    mockMvc.perform(get("/expenses/trips/{id}", TRIP)).andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }

  @Test
  void rejectsInvalidBodiesBeforeTheServiceSeesThem() throws Exception {
    String[] bad = {
        "{\"amount\":\"5\",\"currency\":\"USD\"}",
        "{\"description\":\"\",\"amount\":\"5\",\"currency\":\"USD\"}",
        "{\"description\":\"" + "x".repeat(121) + "\",\"amount\":\"5\",\"currency\":\"USD\"}",
        "{\"description\":\"x\",\"currency\":\"USD\"}",
        "{\"description\":\"x\",\"amount\":\"abc\",\"currency\":\"USD\"}",
        "{\"description\":\"x\",\"amount\":\"5\"}",
        "{\"description\":\"x\",\"amount\":\"5\",\"currency\":\"US\"}",
        "{\"description\":\"x\",\"amount\":\"5\",\"currency\":\"USD\",\"category\":\"BOATS\"}",
        "{\"description\":\"x\",\"amount\":\"5\",\"currency\":\"USD\",\"spentOn\":\"not-a-date\"}",
    };
    for (String body : bad) {
      mockMvc.perform(post("/expenses/trips/{id}/items", TRIP).header("X-User-Id", "u1")
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(service);
  }

  @Test
  void validationErrorsNameTheField() throws Exception {
    mockMvc.perform(post("/expenses/trips/{id}/items", TRIP).header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"\",\"amount\":\"5\",\"currency\":\"USD\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details.description").value("Description is required"));
  }

  @Test
  void mapsServiceErrorsToStatusCodes() throws Exception {
    when(service.list(TRIP, "stranger")).thenThrow(new AccessDeniedException("You are not a member of this trip"));
    when(service.list(TRIP, "late")).thenThrow(new NotFoundException("Trip not found"));
    when(service.list(TRIP, "down")).thenThrow(new ServiceUnavailableException("Trips service is not reachable"));

    mockMvc.perform(get("/expenses/trips/{id}", TRIP).header("X-User-Id", "stranger")).andExpect(status().isForbidden());
    mockMvc.perform(get("/expenses/trips/{id}", TRIP).header("X-User-Id", "late")).andExpect(status().isNotFound());
    mockMvc.perform(get("/expenses/trips/{id}", TRIP).header("X-User-Id", "down"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.message").value("Trips service is not reachable"));
  }

  @Test
  void updatesAndDeletes() throws Exception {
    when(service.update(eq(TRIP), eq(ITEM), eq("u1"), any())).thenReturn(sample());

    mockMvc.perform(put("/expenses/trips/{t}/items/{i}", TRIP, ITEM).header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON).content(VALID))
        .andExpect(status().isOk());
    mockMvc.perform(delete("/expenses/trips/{t}/items/{i}", TRIP, ITEM).header("X-User-Id", "u1"))
        .andExpect(status().isNoContent());
    verify(service).delete(TRIP, ITEM, "u1");
  }

  @Test
  void aBusinessRuleFailureIsABadRequestWithItsMessage() throws Exception {
    when(service.create(eq(TRIP), eq("u1"), any())).thenThrow(new InvalidRequestException("Amount must be positive"));

    mockMvc.perform(post("/expenses/trips/{id}/items", TRIP).header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON).content(VALID))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Amount must be positive"));
  }
}
