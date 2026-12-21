package com.travelbuddy.analyticsservice.consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract tests proving {@link SchemaValidator} enforces full Draft 2020-12 rules across
 * {@code shared-events/schemas/} and {@code shared-events/fixtures/}, blocks forbidden PII/amount
 * keys in every schema, and strips fat producer fields cleanly on server topics.
 */
class SchemaValidatorTest {

  private static final Path SHARED_EVENTS = Path.of("../../shared-events");
  private static final Set<String> FORBIDDEN_PROPERTY_NAMES = Set.of(
      "email", "name", "fullname", "username", "password", "token", "title", "notes", "usernotes",
      "description", "amount", "amountminor", "estimatedcost", "price", "cost", "prompt", "message",
      "reply", "rawurl", "url", "query", "querystring", "searchtext", "ip", "ipaddress", "useragent");

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final SchemaValidator validator = new SchemaValidator(objectMapper);

  @Test
  void loadsAll29SchemasAndDeclaresNoForbiddenPiiOrAmountFields() throws IOException {
    assertThat(validator.schemaCount()).isEqualTo(29);
    assertThat(validator.schemaKeys()).doesNotContain("ChatTurnFinished.v1");

    try (Stream<Path> files = Files.list(SHARED_EVENTS.resolve("schemas"))) {
      List<Path> schemas = files.filter(p -> p.toString().endsWith(".json")).sorted().toList();
      for (Path path : schemas) {
        JsonNode node = objectMapper.readTree(Files.readString(path));
        assertThat(node.path("additionalProperties").asBoolean())
            .as("schema %s must set additionalProperties=false", path.getFileName())
            .isFalse();
        JsonNode properties = node.get("properties");
        if (properties != null && properties.isObject()) {
          for (String field : properties.propertyNames()) {
            assertThat(FORBIDDEN_PROPERTY_NAMES)
                .as("schema %s must not declare forbidden field '%s'", path.getFileName(), field)
                .doesNotContain(field.toLowerCase());
          }
        }
      }
    }
  }

  @ParameterizedTest
  @MethodSource("validFixtures")
  void validFixturesPassStrictValidation(Path fixture) throws IOException {
    JsonNode event = objectMapper.readTree(Files.readString(fixture));
    ValidationResult result = validator.validate(event, false);

    assertThat(result.valid())
        .as("expected %s to pass, got errors: %s", fixture.getFileName(), result.errors())
        .isTrue();
    assertThat(result.errors()).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("invalidFixtures")
  void invalidFixturesFailStrictValidation(Path fixture) throws IOException {
    JsonNode event = objectMapper.readTree(Files.readString(fixture));
    ValidationResult result = validator.validate(event, false);

    assertThat(result.valid())
        .as("expected %s to fail validation", fixture.getFileName())
        .isFalse();
    assertThat(result.errors()).isNotEmpty();
  }

  @Test
  void fatServerEventsStripDisallowedFieldsWhenProjectionEnabled() {
    String rawMemberInvited = """
        {
          "eventId": "66666666-6666-4666-8666-666666666699",
          "eventType": "MemberInvited",
          "schemaVersion": 1,
          "occurredAt": "2026-12-20T14:03:11.204Z",
          "actorId": "11111111-1111-4111-8111-111111111111",
          "tripId": "22222222-2222-4222-8222-222222222222",
          "producer": "itinerary-service",
          "source": "server",
          "data": {
            "invitationId": "44444444-4444-4444-8444-444444444444",
            "inviteeId": "77777777-7777-4777-8777-777777777777",
            "role": "EDITOR",
            "method": "email",
            "tripTitle": "Kyoto in spring",
            "inviteeEmail": "bob@example.com"
          }
        }
        """;

    ValidationResult result = validator.validate(objectMapper.readTree(rawMemberInvited), true);

    assertThat(result.valid()).isTrue();
    assertThat(result.projectedData().has("tripTitle")).isFalse();
    assertThat(result.projectedData().has("inviteeEmail")).isFalse();
    assertThat(result.projectedData().path("role").asString()).isEqualTo("EDITOR");
  }

  @Test
  void fatExpenseEventStripsAmountMinorBeforeStorage() {
    String rawExpenseAdded = """
        {
          "eventId": "66666666-6666-4666-8666-666666666698",
          "eventType": "ExpenseAdded",
          "schemaVersion": 1,
          "occurredAt": "2026-12-20T14:03:11.204Z",
          "actorId": "11111111-1111-4111-8111-111111111111",
          "tripId": "22222222-2222-4222-8222-222222222222",
          "producer": "expense-service",
          "source": "server",
          "data": {
            "category": "FOOD",
            "currency": "JPY",
            "amountMinor": 480000,
            "description": "Ramen dinner"
          }
        }
        """;

    ValidationResult result = validator.validate(objectMapper.readTree(rawExpenseAdded), true);

    assertThat(result.valid()).isTrue();
    assertThat(result.projectedData().has("amountMinor")).isFalse();
    assertThat(result.projectedData().has("description")).isFalse();
    assertThat(result.projectedData().path("category").asString()).isEqualTo("FOOD");
    assertThat(result.projectedData().path("currency").asString()).isEqualTo("JPY");
  }

  @Test
  void browserEventRemainsStrictlyClosedEvenWhenProjectionFlagIsTrue() {
    String browserWithExtra = """
        {
          "eventId": "55555555-5555-4555-8555-555555555599",
          "eventType": "TripFiltersUsed",
          "schemaVersion": 1,
          "occurredAt": "2026-12-20T14:03:11.204Z",
          "source": "browser",
          "data": {
            "filter": "search",
            "resultBucket": "1-5",
            "query": "Kyoto"
          }
        }
        """;

    ValidationResult result = validator.validate(objectMapper.readTree(browserWithExtra), true);

    assertThat(result.valid()).isFalse();
    assertThat(result.projectedData().has("query")).isFalse();
  }

  @Test
  void invalidUuidAndDateTimeFormatsAreRejected() {
    String badFormats = """
        {
          "eventId": "not-a-uuid",
          "eventType": "UserRegistered",
          "schemaVersion": 1,
          "occurredAt": "yesterday",
          "source": "server",
          "data": {}
        }
        """;

    ValidationResult result = validator.validate(objectMapper.readTree(badFormats), true);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).hasSizeGreaterThanOrEqualTo(2);
  }

  static Stream<Path> validFixtures() throws IOException {
    return listJsonFiles(SHARED_EVENTS.resolve("fixtures/valid"));
  }

  static Stream<Path> invalidFixtures() throws IOException {
    return listJsonFiles(SHARED_EVENTS.resolve("fixtures/invalid"));
  }

  private static Stream<Path> listJsonFiles(Path dir) throws IOException {
    return Files.list(dir).filter(p -> p.toString().endsWith(".json")).sorted().toList().stream();
  }
}
