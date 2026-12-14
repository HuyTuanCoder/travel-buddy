package com.travelbuddy.expenseservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.travelbuddy.expenseservice.exception.InvalidRequestException;
import java.math.BigDecimal;
import java.util.Currency;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyRulesTest {

  private static final Currency USD = Currency.getInstance("USD");
  private static final Currency JPY = Currency.getInstance("JPY");

  @Test
  void acceptsAnAmountAndScalesItToTheCurrency() {
    assertEquals(new BigDecimal("12.50"), MoneyRules.validAmount(new BigDecimal("12.5"), USD));
    assertEquals(new BigDecimal("2400"), MoneyRules.validAmount(new BigDecimal("2400"), JPY));
    assertEquals(new BigDecimal("2400"), MoneyRules.validAmount(new BigDecimal("2400.00"), JPY));
    assertEquals(new BigDecimal("100.00"), MoneyRules.validAmount(new BigDecimal("1E+2"), USD));
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"0|Amount must be more than 0", "-5|Amount must be more than 0",
      "12.345|USD allows at most 2 decimals", "10000000|Amount must be at most 9,999,999.99"})
  void rejectsBadDollarAmounts(String amount, String message) {
    InvalidRequestException e = assertThrows(InvalidRequestException.class,
        () -> MoneyRules.validAmount(new BigDecimal(amount), USD));
    assertEquals(message, e.getMessage());
  }

  @Test
  void rejectsNullAndDecimalsInAZeroDecimalCurrency() {
    assertThrows(InvalidRequestException.class, () -> MoneyRules.validAmount(null, USD));
    InvalidRequestException e = assertThrows(InvalidRequestException.class,
        () -> MoneyRules.validAmount(new BigDecimal("2400.5"), JPY));
    assertEquals("JPY has no decimals", e.getMessage());
  }

  @Test
  void acceptsTheLargestAmount() {
    assertEquals(new BigDecimal("9999999.99"), MoneyRules.validAmount(new BigDecimal("9999999.99"), USD));
  }

  @Test
  void readsCurrencyCodesIgnoringCaseAndSpaces() {
    assertEquals(USD, MoneyRules.currency(" usd "));
  }

  @ParameterizedTest
  @ValueSource(strings = {"XYZ", "US", "12$", ""})
  void rejectsUnknownCurrencies(String code) {
    assertEquals("Unknown currency", assertThrows(InvalidRequestException.class, () -> MoneyRules.currency(code)).getMessage());
  }

  @Test
  void showsStoredAmountsWithTheCurrencysOwnDecimals() {
    assertEquals("12.50", MoneyRules.display(new BigDecimal("12.50"), "USD"));
    assertEquals("2400", MoneyRules.display(new BigDecimal("2400.00"), "JPY"));
  }

  @Test
  void sumsOfCentsStayExact() {
    BigDecimal sum = new BigDecimal("0.10").add(new BigDecimal("0.20"));
    assertEquals("0.30", MoneyRules.display(sum, "USD"));
  }
}
