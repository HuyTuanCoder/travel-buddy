package com.travelbuddy.itineraryservice.controller;

import com.travelbuddy.itineraryservice.dto.SuggestionResponse;
import com.travelbuddy.itineraryservice.dto.UpsertSuggestionRequest;
import com.travelbuddy.itineraryservice.service.SuggestionReviewService;
import com.travelbuddy.itineraryservice.service.SuggestionService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/itineraries")
public class SuggestionController {

  private static final Logger log = LoggerFactory.getLogger(SuggestionController.class);

  private final SuggestionService suggestionService;
  private final SuggestionReviewService reviewService;

  public SuggestionController(SuggestionService suggestionService, SuggestionReviewService reviewService) {
    this.suggestionService = suggestionService;
    this.reviewService = reviewService;
  }

  // GET /itineraries/{id}/suggestions — the caller's own suggestions plus everyone's sent ones
  @GetMapping("/{id}/suggestions")
  public ResponseEntity<List<SuggestionResponse>> list(
      @PathVariable UUID id,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] GET /itineraries/{}/suggestions | userId={}", id, userId);
    return ResponseEntity.ok(suggestionService.list(id, userId));
  }

  // POST /itineraries/{id}/suggestions — create a suggestion or update the caller's existing one (autosave)
  @PostMapping("/{id}/suggestions")
  public ResponseEntity<SuggestionResponse> upsert(
      @PathVariable UUID id,
      @Valid @RequestBody UpsertSuggestionRequest request,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] POST /itineraries/{}/suggestions | userId={}", id, userId);
    return ResponseEntity.ok(suggestionService.upsert(id, request, userId));
  }

  // POST /itineraries/{id}/suggestions/send — publish all of the caller's unsent suggestions
  @PostMapping("/{id}/suggestions/send")
  public ResponseEntity<List<SuggestionResponse>> send(
      @PathVariable UUID id,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] POST /itineraries/{}/suggestions/send | userId={}", id, userId);
    return ResponseEntity.ok(suggestionService.send(id, userId));
  }

  // DELETE /itineraries/{id}/suggestions/unsent — Discard all
  @DeleteMapping("/{id}/suggestions/unsent")
  public ResponseEntity<Void> discardAllUnsent(
      @PathVariable UUID id,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] DELETE /itineraries/{}/suggestions/unsent | userId={}", id, userId);
    suggestionService.discardAllUnsent(id, userId);
    return ResponseEntity.noContent().build();
  }

  // POST /itineraries/suggestions/{suggestionId}/withdraw — take a sent suggestion back
  @PostMapping("/suggestions/{suggestionId}/withdraw")
  public ResponseEntity<SuggestionResponse> withdraw(
      @PathVariable UUID suggestionId,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] POST /itineraries/suggestions/{}/withdraw | userId={}", suggestionId, userId);
    return ResponseEntity.ok(suggestionService.withdraw(suggestionId, userId));
  }

  // DELETE /itineraries/suggestions/{suggestionId} — delete one unsent suggestion
  @DeleteMapping("/suggestions/{suggestionId}")
  public ResponseEntity<Void> delete(
      @PathVariable UUID suggestionId,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] DELETE /itineraries/suggestions/{} | userId={}", suggestionId, userId);
    suggestionService.delete(suggestionId, userId);
    return ResponseEntity.noContent().build();
  }

  // POST /itineraries/suggestions/{suggestionId}/accept — apply a sent suggestion to the itinerary
  @PostMapping("/suggestions/{suggestionId}/accept")
  public ResponseEntity<SuggestionResponse> accept(
      @PathVariable UUID suggestionId,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] POST /itineraries/suggestions/{}/accept | userId={}", suggestionId, userId);
    return ResponseEntity.ok(reviewService.accept(suggestionId, userId));
  }

  // POST /itineraries/suggestions/{suggestionId}/reject — decline a sent suggestion
  @PostMapping("/suggestions/{suggestionId}/reject")
  public ResponseEntity<SuggestionResponse> reject(
      @PathVariable UUID suggestionId,
      @RequestHeader("X-User-Id") String userId) {

    log.info("[Controller] POST /itineraries/suggestions/{}/reject | userId={}", suggestionId, userId);
    return ResponseEntity.ok(reviewService.reject(suggestionId, userId));
  }
}
