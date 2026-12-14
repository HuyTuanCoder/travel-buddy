package com.travelbuddy.expenseservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.travelbuddy.expenseservice.access.TripAccess;
import com.travelbuddy.expenseservice.access.TripRole;
import com.travelbuddy.expenseservice.dto.ExpenseRequest;
import com.travelbuddy.expenseservice.dto.ExpenseResponse;
import com.travelbuddy.expenseservice.dto.TripExpensesResponse;
import com.travelbuddy.expenseservice.exception.AccessDeniedException;
import com.travelbuddy.expenseservice.exception.InvalidRequestException;
import com.travelbuddy.expenseservice.exception.NotFoundException;
import com.travelbuddy.expenseservice.model.ExpenseCategory;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The charge rules against a real in-memory database, with the trips service replaced by fixed answers. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ExpenseService.class)
class ExpenseServiceTest {

  private static final String OWNER = "owner";
  private static final String EDITOR = "editor";
  private static final String OTHER_EDITOR = "editor-2";
  private static final String VIEWER = "viewer";
  private static final String STRANGER = "stranger";

  private final UUID trip = UUID.randomUUID();
  private final UUID otherTrip = UUID.randomUUID();

  @Autowired private ExpenseService service;
  @Autowired private EntityManager entityManager;
  @MockitoBean private TripAccess tripAccess;

  @BeforeEach
  void roles() {
    doThrow(new AccessDeniedException("not a member")).when(tripAccess).roleOf(any(), any());
    for (UUID id : new UUID[] {trip, otherTrip}) {
      doReturn(TripRole.OWNER).when(tripAccess).roleOf(id, OWNER);
      doReturn(TripRole.EDITOR).when(tripAccess).roleOf(id, EDITOR);
      doReturn(TripRole.EDITOR).when(tripAccess).roleOf(id, OTHER_EDITOR);
      doReturn(TripRole.VIEWER).when(tripAccess).roleOf(id, VIEWER);
    }
  }

  private ExpenseRequest charge(String description, String amount, String currency) {
    return new ExpenseRequest(description, new BigDecimal(amount), currency, null, null, null);
  }

  private ExpenseResponse add(UUID tripId, String userId, String description, String amount, String currency) {
    ExpenseResponse created = service.create(tripId, userId, charge(description, amount, currency));
    entityManager.flush();
    entityManager.clear();
    return created;
  }

  @Test
  void anEditorAddsAChargeWithDefaults() {
    ExpenseResponse created = service.create(trip, EDITOR, charge("  Ramen ", "24", "usd"));

    assertEquals("Ramen", created.description());
    assertEquals("24.00", created.amount());
    assertEquals("USD", created.currency());
    assertEquals(ExpenseCategory.OTHER, created.category());
    assertEquals(EDITOR, created.paidBy());
    assertEquals(EDITOR, created.createdBy());
  }

  @Test
  void keepsTheCategoryDateAndPayerGiven() {
    ExpenseRequest request = new ExpenseRequest("Taxi", new BigDecimal("2400"), "JPY", ExpenseCategory.TRANSPORT,
        LocalDate.of(2026, 4, 5), OWNER);

    ExpenseResponse created = service.create(trip, EDITOR, request);

    assertEquals("2400", created.amount());
    assertEquals(ExpenseCategory.TRANSPORT, created.category());
    assertEquals(LocalDate.of(2026, 4, 5), created.spentOn());
    assertEquals(OWNER, created.paidBy());
    assertEquals(EDITOR, created.createdBy());
  }

  @Test
  void aViewerOrAStrangerCannotAdd() {
    assertThrows(AccessDeniedException.class, () -> service.create(trip, VIEWER, charge("x", "1", "USD")));
    assertThrows(AccessDeniedException.class, () -> service.create(trip, STRANGER, charge("x", "1", "USD")));
  }

  @Test
  void thePayerMustBeAMemberOfTheTrip() {
    ExpenseRequest request = new ExpenseRequest("Dinner", new BigDecimal("10"), "USD", null, null, STRANGER);
    InvalidRequestException e = assertThrows(InvalidRequestException.class, () -> service.create(trip, OWNER, request));
    assertEquals("Paid by must be a member of this trip", e.getMessage());
  }

  @Test
  void rejectsBadMoneyAndBlankDescriptions() {
    assertThrows(InvalidRequestException.class, () -> service.create(trip, OWNER, charge("x", "0", "USD")));
    assertThrows(InvalidRequestException.class, () -> service.create(trip, OWNER, charge("x", "5.5", "JPY")));
    assertThrows(InvalidRequestException.class, () -> service.create(trip, OWNER, charge("x", "5", "ZZZ")));
    assertThrows(InvalidRequestException.class, () -> service.create(trip, OWNER, charge("   ", "5", "USD")));
  }

  @Test
  void listsNewestFirstWithExactTotalsPerCurrency() throws InterruptedException {
    add(trip, OWNER, "first", "0.10", "USD");
    Thread.sleep(5);
    add(trip, OWNER, "second", "0.20", "USD");
    Thread.sleep(5);
    add(trip, EDITOR, "ramen", "2400", "JPY");
    add(otherTrip, OWNER, "elsewhere", "99", "USD");

    TripExpensesResponse all = service.list(trip, VIEWER);

    assertEquals(3, all.count());
    assertEquals("ramen", all.items().get(0).description());
    assertEquals("first", all.items().get(2).description());
    assertEquals(2, all.totals().size());
    assertEquals(new TripExpensesResponse.CurrencyTotal("JPY", "2400"), all.totals().get(0));
    assertEquals(new TripExpensesResponse.CurrencyTotal("USD", "0.30"), all.totals().get(1));
  }

  @Test
  void aTripWithNoChargesHasNoTotals() {
    TripExpensesResponse empty = service.list(trip, OWNER);
    assertEquals(0, empty.count());
    assertTrue(empty.totals().isEmpty());
  }

  @Test
  void aStrangerCannotReadTheList() {
    assertThrows(AccessDeniedException.class, () -> service.list(trip, STRANGER));
  }

  @Test
  void theAuthorEditsTheirOwnChargeAndTheOwnerEditsAny() {
    ExpenseResponse created = add(trip, EDITOR, "Ramen", "20", "USD");

    ExpenseResponse edited = service.update(trip, created.id(), EDITOR, charge("Ramen and beer", "31.5", "USD"));
    assertEquals("Ramen and beer", edited.description());
    assertEquals("31.50", edited.amount());
    assertEquals(EDITOR, edited.createdBy());

    ExpenseResponse byOwner = service.update(trip, created.id(), OWNER, charge("Fixed", "30", "USD"));
    assertEquals("Fixed", byOwner.description());
  }

  @Test
  void anotherEditorAViewerOrAStrangerCannotChangeIt() {
    ExpenseResponse created = add(trip, EDITOR, "Ramen", "20", "USD");

    assertThrows(AccessDeniedException.class, () -> service.update(trip, created.id(), OTHER_EDITOR, charge("x", "1", "USD")));
    assertThrows(AccessDeniedException.class, () -> service.delete(trip, created.id(), OTHER_EDITOR));
    assertThrows(AccessDeniedException.class, () -> service.delete(trip, created.id(), VIEWER));
    assertThrows(AccessDeniedException.class, () -> service.delete(trip, created.id(), STRANGER));
  }

  @Test
  void deletesAChargeAndTheTotalFollows() {
    ExpenseResponse keep = add(trip, OWNER, "keep", "10", "USD");
    ExpenseResponse drop = add(trip, EDITOR, "drop", "5", "USD");

    service.delete(trip, drop.id(), EDITOR);
    entityManager.flush();
    entityManager.clear();

    TripExpensesResponse after = service.list(trip, OWNER);
    assertEquals(1, after.count());
    assertEquals(keep.id(), after.items().get(0).id());
    assertEquals("10.00", after.totals().get(0).amount());
  }

  @Test
  void aChargeIsOnlyReachableThroughItsOwnTrip() {
    ExpenseResponse created = add(trip, OWNER, "Ramen", "20", "USD");

    assertThrows(NotFoundException.class, () -> service.update(otherTrip, created.id(), OWNER, charge("x", "1", "USD")));
    assertThrows(NotFoundException.class, () -> service.delete(otherTrip, created.id(), OWNER));
    assertThrows(NotFoundException.class, () -> service.delete(trip, UUID.randomUUID(), OWNER));
    assertEquals(1, service.list(trip, OWNER).count());
  }

  @Test
  void aFailedAccessCheckStopsBeforeAnythingIsWritten() {
    doThrow(new com.travelbuddy.expenseservice.exception.ServiceUnavailableException("down"))
        .when(tripAccess).roleOf(eq(trip), eq("ghost"));

    assertThrows(com.travelbuddy.expenseservice.exception.ServiceUnavailableException.class,
        () -> service.create(trip, "ghost", charge("x", "1", "USD")));
    assertEquals(0, service.list(trip, OWNER).count());
  }
}
