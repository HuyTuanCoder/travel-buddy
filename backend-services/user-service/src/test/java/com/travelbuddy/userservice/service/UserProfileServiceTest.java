package com.travelbuddy.userservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelbuddy.userservice.dto.ProfileResponse;
import com.travelbuddy.userservice.exception.InvalidRequestException;
import com.travelbuddy.userservice.exception.ProfileNotFoundException;
import com.travelbuddy.userservice.repository.UserProfileRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;

/** Profiles against a real in-memory database: creation on first use, lookup, rename and batch. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(UserProfileService.class)
class UserProfileServiceTest {

  private static final String NHU = UUID.randomUUID().toString();
  private static final String ALEX = UUID.randomUUID().toString();

  @Autowired private UserProfileService service;
  @Autowired private UserProfileRepository repository;

  @Test
  void firstCallCreatesAProfileNamedAfterTheEmailsLocalPart() {
    ProfileResponse me = service.getOrCreateMe(NHU, "Nhu.Dinh@Example.com");

    assertEquals(UUID.fromString(NHU), me.id());
    assertEquals("Nhu.Dinh", me.displayName());
    assertEquals("nhu.dinh@example.com", me.email());
  }

  @Test
  void secondCallReturnsTheSameProfileEvenIfTheNameWasChanged() {
    service.getOrCreateMe(NHU, "nhu@example.com");
    service.updateDisplayName(NHU, "  Nhu Dinh  ");

    ProfileResponse again = service.getOrCreateMe(NHU, "nhu@example.com");

    assertEquals("Nhu Dinh", again.displayName());
    assertEquals(1, repository.count());
  }

  @Test
  void aSessionWithoutAnEmailCannotCreateAProfile() {
    assertThrows(InvalidRequestException.class, () -> service.getOrCreateMe(NHU, ""));
    assertThrows(InvalidRequestException.class, () -> service.getOrCreateMe(NHU, "  "));
    assertEquals(0, repository.count());
  }

  @Test
  void anIdThatIsNotAUuidIsRejected() {
    assertThrows(InvalidRequestException.class, () -> service.getOrCreateMe("not-a-uuid", "a@b.co"));
  }

  @Test
  void renamingBeforeAProfileExistsIsNotFound() {
    assertThrows(ProfileNotFoundException.class, () -> service.updateDisplayName(NHU, "Nhu"));
  }

  @Test
  void lookupByEmailIgnoresCaseAndSpaces() {
    service.getOrCreateMe(ALEX, "alex@example.com");

    assertEquals(UUID.fromString(ALEX), service.lookupByEmail("  ALEX@Example.com ").id());
  }

  @Test
  void lookupOfAnUnknownEmailIsNotFoundWithAClearMessage() {
    ProfileNotFoundException e =
        assertThrows(ProfileNotFoundException.class, () -> service.lookupByEmail("nobody@example.com"));
    assertEquals("No Travel Buddy account uses that email", e.getMessage());
  }

  @Test
  void batchReturnsKnownProfilesAndSkipsUnknownAndMalformedIds() {
    service.getOrCreateMe(NHU, "nhu@example.com");
    service.getOrCreateMe(ALEX, "alex@example.com");

    List<ProfileResponse> found = service.batch(
        List.of(NHU, UUID.randomUUID().toString(), "garbage", NHU, ALEX));

    assertEquals(2, found.size());
    assertTrue(found.stream().anyMatch(p -> p.email().equals("nhu@example.com")));
    assertTrue(found.stream().anyMatch(p -> p.email().equals("alex@example.com")));
  }

  @Test
  void batchOfNothingIsEmpty() {
    assertTrue(service.batch(List.of()).isEmpty());
  }
}
