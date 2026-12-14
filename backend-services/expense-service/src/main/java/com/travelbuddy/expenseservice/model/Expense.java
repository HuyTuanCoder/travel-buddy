package com.travelbuddy.expenseservice.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One charge on a trip. The trip lives in itinerary-service, so tripId has no foreign key: access to a trip is
 * checked over HTTP, never by reading the itinerary schema.
 */
@Entity
@Table(name = "expenses", indexes = @Index(name = "idx_expenses_trip", columnList = "trip_id"))
public class Expense {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "trip_id", nullable = false, updatable = false)
  private UUID tripId;

  @Column(nullable = false, length = 120)
  private String description;

  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal amount;

  // ISO 4217 code, e.g. USD or JPY
  @Column(nullable = false, length = 3)
  private String currency;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private ExpenseCategory category;

  // The day of the charge as a plain calendar date; optional
  @Column(name = "spent_on")
  private LocalDate spentOn;

  // Who paid. Stored now so splitting a charge later needs no migration.
  @Column(name = "paid_by", nullable = false)
  private String paidBy;

  @Column(name = "created_by", nullable = false, updatable = false)
  private String createdBy;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @PrePersist
  protected void onCreate() {
    createdAt = Instant.now();
    updatedAt = createdAt;
  }

  @PreUpdate
  protected void onUpdate() {
    updatedAt = Instant.now();
  }

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }
  public UUID getTripId() { return tripId; }
  public void setTripId(UUID tripId) { this.tripId = tripId; }
  public String getDescription() { return description; }
  public void setDescription(String description) { this.description = description; }
  public BigDecimal getAmount() { return amount; }
  public void setAmount(BigDecimal amount) { this.amount = amount; }
  public String getCurrency() { return currency; }
  public void setCurrency(String currency) { this.currency = currency; }
  public ExpenseCategory getCategory() { return category; }
  public void setCategory(ExpenseCategory category) { this.category = category; }
  public LocalDate getSpentOn() { return spentOn; }
  public void setSpentOn(LocalDate spentOn) { this.spentOn = spentOn; }
  public String getPaidBy() { return paidBy; }
  public void setPaidBy(String paidBy) { this.paidBy = paidBy; }
  public String getCreatedBy() { return createdBy; }
  public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
}
