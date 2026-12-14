package com.travelbuddy.expenseservice.service;

import com.travelbuddy.expenseservice.exception.InvalidRequestException;

import java.math.BigDecimal;
import java.util.Currency;

/** What counts as a valid amount in a currency. Pure, so it is tested without a database. */
public final class MoneyRules {

  public static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");

  private MoneyRules() {}

  /** The currency for a code like "usd" or "JPY", or a 400 if it is not an ISO 4217 code. */
  public static Currency currency(String code) {
    try {
      return Currency.getInstance(code.trim().toUpperCase());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new InvalidRequestException("Unknown currency");
    }
  }

  /**
   * The amount scaled to the currency's own number of decimals (2 for USD, 0 for JPY). Rejects zero, negatives,
   * anything above {@link #MAX_AMOUNT} and decimals the currency does not have.
   */
  public static BigDecimal validAmount(BigDecimal amount, Currency currency) {
    if (amount == null || amount.signum() <= 0) {
      throw new InvalidRequestException("Amount must be more than 0");
    }
    int decimals = Math.max(currency.getDefaultFractionDigits(), 0);
    if (amount.stripTrailingZeros().scale() > decimals) {
      throw new InvalidRequestException(decimals == 0
          ? currency.getCurrencyCode() + " has no decimals"
          : currency.getCurrencyCode() + " allows at most " + decimals + " decimals");
    }
    if (amount.compareTo(MAX_AMOUNT) > 0) {
      throw new InvalidRequestException("Amount must be at most 9,999,999.99");
    }
    return amount.setScale(decimals);
  }

  /** A stored amount shown with the currency's own decimals, as a plain string ("12.50", "2400"). */
  public static String display(BigDecimal amount, String currencyCode) {
    int decimals = Math.max(Currency.getInstance(currencyCode).getDefaultFractionDigits(), 0);
    return amount.setScale(decimals, java.math.RoundingMode.UNNECESSARY).toPlainString();
  }
}
