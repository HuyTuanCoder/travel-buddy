package com.travelbuddy.expenseservice.dto;

import java.util.List;

/** Everything the expenses panel shows: the charges (newest first) and the total in each currency. */
public record TripExpensesResponse(List<ExpenseResponse> items, List<CurrencyTotal> totals, int count) {

  /** The sum of a trip's charges in one currency; currencies are never converted into each other. */
  public record CurrencyTotal(String currency, String amount) {}
}
