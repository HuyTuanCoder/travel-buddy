package com.travelbuddy.expenseservice.repository;

import com.travelbuddy.expenseservice.model.Expense;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExpenseRepository extends JpaRepository<Expense, UUID> {

  List<Expense> findByTripIdOrderByCreatedAtDesc(UUID tripId);

  Optional<Expense> findByIdAndTripId(UUID id, UUID tripId);

  /** One row per currency: the exact sum, computed by the database. */
  interface CurrencyTotalRow {
    String getCurrency();
    BigDecimal getAmount();
  }

  @Query("select e.currency as currency, sum(e.amount) as amount from Expense e "
      + "where e.tripId = :tripId group by e.currency order by e.currency")
  List<CurrencyTotalRow> totalsByCurrency(@Param("tripId") UUID tripId);
}
