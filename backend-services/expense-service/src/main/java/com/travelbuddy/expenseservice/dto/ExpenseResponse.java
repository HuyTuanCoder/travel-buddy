package com.travelbuddy.expenseservice.dto;

import com.travelbuddy.expenseservice.model.Expense;
import com.travelbuddy.expenseservice.model.ExpenseCategory;
import com.travelbuddy.expenseservice.service.MoneyRules;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One charge. The amount is a string with the currency's own decimals so no client rounds money as a float. */
public record ExpenseResponse(
    UUID id,
    UUID tripId,
    String description,
    String amount,
    String currency,
    ExpenseCategory category,
    LocalDate spentOn,
    String paidBy,
    String createdBy,
    Instant createdAt,
    Instant updatedAt) {

  public static ExpenseResponse of(Expense e) {
    return new ExpenseResponse(e.getId(), e.getTripId(), e.getDescription(),
        MoneyRules.display(e.getAmount(), e.getCurrency()), e.getCurrency(), e.getCategory(), e.getSpentOn(),
        e.getPaidBy(), e.getCreatedBy(), e.getCreatedAt(), e.getUpdatedAt());
  }
}
