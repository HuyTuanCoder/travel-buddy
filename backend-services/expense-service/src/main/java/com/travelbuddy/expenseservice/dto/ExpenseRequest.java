package com.travelbuddy.expenseservice.dto;

import com.travelbuddy.expenseservice.model.ExpenseCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Body of POST and PUT. Amount and currency rules that depend on each other (JPY has no decimals) are checked
 * in {@code MoneyRules}. category defaults to OTHER and paidBy to the caller.
 */
public record ExpenseRequest(
    @NotBlank(message = "Description is required")
    @Size(max = 120, message = "Description must be at most 120 characters")
    String description,
    @NotNull(message = "Amount is required")
    BigDecimal amount,
    @NotBlank(message = "Currency is required")
    @Size(min = 3, max = 3, message = "Currency must be a 3-letter code")
    String currency,
    ExpenseCategory category,
    LocalDate spentOn,
    String paidBy) {
}
