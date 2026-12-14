package com.travelbuddy.expenseservice.service;

import com.travelbuddy.expenseservice.access.TripAccess;
import com.travelbuddy.expenseservice.access.TripRole;
import com.travelbuddy.expenseservice.dto.ExpenseRequest;
import com.travelbuddy.expenseservice.dto.ExpenseResponse;
import com.travelbuddy.expenseservice.dto.TripExpensesResponse;
import com.travelbuddy.expenseservice.exception.AccessDeniedException;
import com.travelbuddy.expenseservice.exception.InvalidRequestException;
import com.travelbuddy.expenseservice.exception.NotFoundException;
import com.travelbuddy.expenseservice.model.Expense;
import com.travelbuddy.expenseservice.model.ExpenseCategory;
import com.travelbuddy.expenseservice.repository.ExpenseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * Charges on a trip. Who may do what:
 * any member reads; OWNER and EDITOR add; a charge is changed or deleted by the person who added it
 * (while still an owner or editor) or by the trip's owner. Whether the caller is a member comes from
 * {@link TripAccess}, asked on every call.
 */
@Service
public class ExpenseService {

  private final ExpenseRepository expenses;
  private final TripAccess tripAccess;

  public ExpenseService(ExpenseRepository expenses, TripAccess tripAccess) {
    this.expenses = expenses;
    this.tripAccess = tripAccess;
  }

  @Transactional(readOnly = true)
  public TripExpensesResponse list(UUID tripId, String userId) {
    tripAccess.roleOf(tripId, userId);
    List<ExpenseResponse> items = expenses.findByTripIdOrderByCreatedAtDesc(tripId).stream()
        .map(ExpenseResponse::of).toList();
    List<TripExpensesResponse.CurrencyTotal> totals = expenses.totalsByCurrency(tripId).stream()
        .map(row -> new TripExpensesResponse.CurrencyTotal(
            row.getCurrency(), MoneyRules.display(row.getAmount(), row.getCurrency())))
        .toList();
    return new TripExpensesResponse(items, totals, items.size());
  }

  @Transactional
  public ExpenseResponse create(UUID tripId, String userId, ExpenseRequest request) {
    TripRole role = tripAccess.roleOf(tripId, userId);
    if (role == TripRole.VIEWER) {
      throw new AccessDeniedException("Viewers cannot add expenses");
    }
    Expense expense = new Expense();
    expense.setTripId(tripId);
    expense.setCreatedBy(userId);
    apply(expense, tripId, userId, request);
    return ExpenseResponse.of(expenses.save(expense));
  }

  @Transactional
  public ExpenseResponse update(UUID tripId, UUID expenseId, String userId, ExpenseRequest request) {
    Expense expense = findChangeable(tripId, expenseId, userId);
    apply(expense, tripId, userId, request);
    return ExpenseResponse.of(expenses.save(expense));
  }

  @Transactional
  public void delete(UUID tripId, UUID expenseId, String userId) {
    expenses.delete(findChangeable(tripId, expenseId, userId));
  }

  // The charge must belong to the trip in the path, so a member of trip A cannot reach trip B's charge by id
  private Expense findChangeable(UUID tripId, UUID expenseId, String userId) {
    TripRole role = tripAccess.roleOf(tripId, userId);
    Expense expense = expenses.findByIdAndTripId(expenseId, tripId)
        .orElseThrow(() -> new NotFoundException("Expense not found"));
    boolean mayChange = role == TripRole.OWNER
        || (role == TripRole.EDITOR && expense.getCreatedBy().equals(userId));
    if (!mayChange) {
      throw new AccessDeniedException("Only the person who added this charge or the trip owner can change it");
    }
    return expense;
  }

  private void apply(Expense expense, UUID tripId, String userId, ExpenseRequest request) {
    String description = request.description().trim();
    if (description.isEmpty()) {
      throw new InvalidRequestException("Description is required");
    }
    Currency currency = MoneyRules.currency(request.currency());
    BigDecimal amount = MoneyRules.validAmount(request.amount(), currency);
    String paidBy = request.paidBy() == null || request.paidBy().isBlank() ? userId : request.paidBy();
    if (!paidBy.equals(userId)) {
      requireMember(tripId, paidBy);
    }
    expense.setDescription(description);
    expense.setAmount(amount);
    expense.setCurrency(currency.getCurrencyCode());
    expense.setCategory(request.category() == null ? ExpenseCategory.OTHER : request.category());
    expense.setSpentOn(request.spentOn());
    expense.setPaidBy(paidBy);
  }

  private void requireMember(UUID tripId, String paidBy) {
    try {
      tripAccess.roleOf(tripId, paidBy);
    } catch (AccessDeniedException e) {
      throw new InvalidRequestException("Paid by must be a member of this trip");
    }
  }
}
