package com.travelbuddy.expenseservice.controller;

import com.travelbuddy.expenseservice.dto.ExpenseRequest;
import com.travelbuddy.expenseservice.dto.ExpenseResponse;
import com.travelbuddy.expenseservice.dto.TripExpensesResponse;
import com.travelbuddy.expenseservice.service.ExpenseService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** X-User-Id is set by the gateway from the verified token; this service is not reachable from outside. */
@RestController
@RequestMapping("/expenses/trips/{tripId}")
public class ExpenseController {

  private final ExpenseService service;

  public ExpenseController(ExpenseService service) {
    this.service = service;
  }

  // GET /expenses/trips/{tripId} — the charges, newest first, and the total per currency
  @GetMapping
  public TripExpensesResponse list(@PathVariable UUID tripId, @RequestHeader("X-User-Id") String userId) {
    return service.list(tripId, userId);
  }

  @PostMapping("/items")
  public ResponseEntity<ExpenseResponse> create(@PathVariable UUID tripId,
                                                @Valid @RequestBody ExpenseRequest request,
                                                @RequestHeader("X-User-Id") String userId) {
    return new ResponseEntity<>(service.create(tripId, userId, request), HttpStatus.CREATED);
  }

  @PutMapping("/items/{id}")
  public ExpenseResponse update(@PathVariable UUID tripId, @PathVariable UUID id,
                                @Valid @RequestBody ExpenseRequest request,
                                @RequestHeader("X-User-Id") String userId) {
    return service.update(tripId, id, userId, request);
  }

  @DeleteMapping("/items/{id}")
  public ResponseEntity<Void> delete(@PathVariable UUID tripId, @PathVariable UUID id,
                                     @RequestHeader("X-User-Id") String userId) {
    service.delete(tripId, id, userId);
    return ResponseEntity.noContent().build();
  }
}
