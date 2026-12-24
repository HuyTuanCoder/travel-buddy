package com.travelbuddy.analyticsservice.consumer;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import com.travelbuddy.analyticsservice.config.AnalyticsConstants;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates analytics event envelopes and payloads against the Draft 2020-12 JSON Schemas packaged
 * under {@code classpath:shared-events/}.
 *
 * <p>Uses {@code networknt/json-schema-validator} 3.x (built for Jackson 3 in Spring Boot 4) with
 * format assertions enabled so {@code uuid}, {@code date-time}, and {@code date} rules are
 * enforced at runtime. Thread-safe after construction: all loaded schemas are immutable maps.
 */
@Component
public class SchemaValidator {

  private static final String ENVELOPE_RESOURCE = "classpath:shared-events/envelope.v1.json";
  private static final String SCHEMAS_PATTERN = "classpath*:shared-events/schemas/*.json";

  private final ObjectMapper objectMapper;
  private final Schema envelopeSchema;
  private final Map<String, RegisteredSchema> eventSchemas;

  public SchemaValidator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
    // Draft 2020-12 treats "format" as annotation-only unless formatAssertionsEnabled is turned on.
    SchemaRegistryConfig config = SchemaRegistryConfig.builder()
        .formatAssertionsEnabled(true)
        .build();
    SchemaRegistry registry = SchemaRegistry.withDefaultDialect(
        SpecificationVersion.DRAFT_2020_12,
        builder -> builder.schemaRegistryConfig(config));

    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    this.envelopeSchema = loadSchema(registry, resolver.getResource(ENVELOPE_RESOURCE));

    Map<String, RegisteredSchema> loaded = new HashMap<>();
    try {
      for (Resource resource : resolver.getResources(SCHEMAS_PATTERN)) {
        String filename = resource.getFilename();
        if (filename == null || !filename.endsWith(".json")) {
          continue;
        }
        String key = filename.substring(0, filename.length() - ".json".length());
        JsonNode schemaNode = readJson(resource);
        Schema schema = registry.getSchema(schemaNode);
        String expectedSource = schemaNode.path("x-event-source").asString("");
        Set<String> allowedKeys = extractPropertyNames(schemaNode);
        loaded.put(key, new RegisteredSchema(schema, expectedSource, allowedKeys));
      }
    } catch (IOException ex) {
      throw new IllegalStateException("Failed to load event JSON Schemas from classpath", ex);
    }

    if (loaded.isEmpty()) {
      throw new IllegalStateException("No event JSON Schemas found under " + SCHEMAS_PATTERN);
    }
    this.eventSchemas = Collections.unmodifiableMap(loaded);
  }

  /**
   * Validates an event envelope and its payload.
   *
   * <p>When {@code projectServerFields} is {@code true} and the event's {@code source} is
   * {@code "server"}, undeclared fat fields (such as {@code tripTitle} or {@code amountMinor})
   * are stripped before payload validation so producer topics owned by other services remain
   * compatible with analytics privacy rules. Browser events are always validated strictly with
   * {@code additionalProperties: false}.
   *
   * @param envelope            parsed event envelope JSON
   * @param projectServerFields true for producer-owned server topics, false for strict validation
   * @return validation result containing any errors and the allow-listed payload node
   */
  public ValidationResult validate(JsonNode envelope, boolean projectServerFields) {
    List<String> errors = new ArrayList<>();
    for (Error error : envelopeSchema.validate(envelope)) {
      errors.add("envelope: " + error.getMessage());
    }
    if (!errors.isEmpty()) {
      return ValidationResult.invalid(errors, null);
    }

    String eventType = envelope.path("eventType").asString("");
    int schemaVersion = envelope.path("schemaVersion").asInt(-1);
    String source = envelope.path("source").asString("");
    String schemaKey = eventType + ".v" + schemaVersion;

    RegisteredSchema registered = eventSchemas.get(schemaKey);
    if (registered == null) {
      return ValidationResult.invalid(List.of("unknown schema '" + schemaKey + "'"), null);
    }

    if (!registered.expectedSource().equals(source)) {
      errors.add("source '" + source + "' does not match schema source '" + registered.expectedSource() + "'");
    }

    JsonNode rawData = envelope.get("data");
    JsonNode candidateData = (projectServerFields && AnalyticsConstants.SOURCE_SERVER.equals(source))
        ? PayloadProjector.allowList(rawData, registered.allowedKeys())
        : rawData;

    for (Error error : registered.schema().validate(candidateData)) {
      errors.add("data: " + error.getMessage());
    }

    JsonNode safeData = PayloadProjector.allowList(rawData, registered.allowedKeys());
    return errors.isEmpty()
        ? ValidationResult.ok(safeData)
        : ValidationResult.invalid(errors, safeData);
  }

  /** Returns the number of loaded event payload schemas. */
  public int schemaCount() {
    return eventSchemas.size();
  }

  /** Returns an immutable snapshot of registered schema keys (e.g. {@code StopAdded.v1}). */
  public Set<String> schemaKeys() {
    return eventSchemas.keySet();
  }

  /** Returns the allow-listed property names for a schema key, or empty if unknown. */
  public Set<String> allowedKeysFor(String eventType, int schemaVersion) {
    RegisteredSchema registered = eventSchemas.get(eventType + ".v" + schemaVersion);
    return registered == null ? Set.of() : registered.allowedKeys();
  }

  private Schema loadSchema(SchemaRegistry registry, Resource resource) {
    return registry.getSchema(readJson(resource));
  }

  private JsonNode readJson(Resource resource) {
    try (InputStream in = resource.getInputStream()) {
      return objectMapper.readTree(in);
    } catch (IOException ex) {
      throw new IllegalStateException("Failed to read schema resource " + resource.getDescription(), ex);
    }
  }

  private static Set<String> extractPropertyNames(JsonNode schemaNode) {
    JsonNode properties = schemaNode.get("properties");
    if (properties == null || !properties.isObject()) {
      return Set.of();
    }
    Set<String> names = new LinkedHashSet<>();
    for (String fieldName : properties.propertyNames()) {
      names.add(fieldName);
    }
    return Collections.unmodifiableSet(names);
  }

  private record RegisteredSchema(Schema schema, String expectedSource, Set<String> allowedKeys) {
  }
}
