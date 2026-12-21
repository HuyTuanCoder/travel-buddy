package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.consumer.SchemaValidator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies {@link ActivityController} enforces identity stamping, size/count/rate caps, envelope
 * filtering, and broker-confirm failure semantics ({@code 503}, never fake {@code 202}).
 */
class ActivityControllerTest {

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final SchemaValidator schemaValidator = new SchemaValidator(objectMapper);
  private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-21T00:00:00Z"), ZoneOffset.UTC);
  private final UserRateLimiter rateLimiter = new UserRateLimiter(fixedClock);
  private final UiEventPublisher publisher = mock(UiEventPublisher.class);
  private final MockMvc mockMvc = MockMvcBuilders
      .standaloneSetup(new ActivityController(objectMapper, schemaValidator, rateLimiter, publisher))
      .build();

  @Test
  void rejectsMissingUserIdWith401() throws Exception {
    mockMvc.perform(post("/activity")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"events\":[" + validPanelEvent("forged-user") + "]}"))
        .andExpect(status().isUnauthorized());

    verify(publisher, never()).publish(any(), any(), any(), any());
  }

  @Test
  void overwritesForgedActorIdStampsServerFieldsAndReturnsRejectedList() throws Exception {
    String unknownEvent = """
        {"eventId":"55555555-5555-4555-8555-555555555510","eventType":"FakeEvent","schemaVersion":1,"occurredAt":"2026-12-21T00:00:00Z","data":{}}
        """;
    String body = "{\"events\":[" + validPanelEvent("forged-user") + "," + unknownEvent + "]}";

    mockMvc.perform(post("/activity")
            .header("X-User-Id", "real-user-1")
            .header("X-Correlation-Id", "corr-123")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.accepted").value(1))
        .andExpect(jsonPath("$.rejected[0].reason").value("unknown eventType"));

    ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
    verify(publisher).publish(eq("real-user-1"), payloadCaptor.capture(), eq("corr-123"), any());

    JsonNode stamped = objectMapper.readTree(payloadCaptor.getValue());
    assertThat(stamped.path("actorId").asString()).isEqualTo("real-user-1");
    assertThat(stamped.path("source").asString()).isEqualTo("browser");
    assertThat(stamped.hasNonNull("receivedAt")).isTrue();
  }

  @Test
  void rejectsOversizedBodyAndBatchOver50EventsWith413() throws Exception {
    String oversized = "x".repeat(ActivityController.MAX_BODY_BYTES + 10);
    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(oversized.getBytes(StandardCharsets.UTF_8)))
        .andExpect(status().isContentTooLarge());

    String fiftyOne = "{\"events\":[" + String.join(",", Collections.nCopies(51, validPanelEvent("u1"))) + "]}";
    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(fiftyOne))
        .andExpect(status().isContentTooLarge());
  }

  @Test
  void enforcesPerUserRateLimitOf100EventsPerMinuteWithRetryAfter() throws Exception {
    String fifty = "{\"events\":[" + String.join(",", Collections.nCopies(50, validPanelEvent("rate-user"))) + "]}";

    mockMvc.perform(post("/activity").header("X-User-Id", "rate-user").contentType(MediaType.APPLICATION_JSON).content(fifty))
        .andExpect(status().isAccepted());
    mockMvc.perform(post("/activity").header("X-User-Id", "rate-user").contentType(MediaType.APPLICATION_JSON).content(fifty))
        .andExpect(status().isAccepted());
    mockMvc.perform(post("/activity")
            .header("X-User-Id", "rate-user")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"events\":[" + validPanelEvent("rate-user") + "]}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"));
  }

  @Test
  void returns503WhenKafkaPublishFailsOrTimesOut() throws Exception {
    doThrow(new BrokerUnavailableException("timeout", null))
        .when(publisher).publish(anyString(), anyString(), any(), any());

    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u-down")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"events\":[" + validPanelEvent("u-down") + "]}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Retry-After", "5"));
  }

  @Test
  void rejectsBlankUserIdWith401() throws Exception {
    mockMvc.perform(post("/activity")
            .header("X-User-Id", "   ")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"events\":[" + validPanelEvent("u1") + "]}"))
        .andExpect(status().isUnauthorized());

    verify(publisher, never()).publish(any(), any(), any(), any());
  }

  @Test
  void rejectsMalformedJsonAndEmptyEventsArrayWith400() throws Exception {
    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u-bad")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{not-json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Malformed JSON body"));

    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u-bad")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"events\":[]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("events must be a non-empty array"));

    mockMvc.perform(post("/activity")
            .header("X-User-Id", "u-bad")
            .contentType(MediaType.APPLICATION_JSON)
            .content("null"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("events must be a non-empty array"));

    verify(publisher, never()).publish(any(), any(), any(), any());
  }

  @Test
  void rejectsInvalidEnvelopesIndividuallyAndAcceptsValidEventsWithTraceparent() throws Exception {
    String body = """
        {
          "droppedSinceLastBatch": 3,
          "events": [
            null,
            "not-an-object",
            {"eventId":"not-a-uuid","eventType":"PanelOpened","occurredAt":"2026-12-21T00:00:00Z","data":{}},
            {"eventId":"55555555-5555-4555-8555-555555555511","eventType":123,"occurredAt":"2026-12-21T00:00:00Z","data":{}},
            {"eventId":"55555555-5555-4555-8555-555555555512","eventType":"PanelOpened","occurredAt":"bad-time","data":{}},
            {"eventId":"55555555-5555-4555-8555-555555555513","eventType":"PanelOpened","occurredAt":"2026-12-21T00:00:00Z","data":"not-an-object"},
            {"eventType":"PanelOpened","occurredAt":"2026-12-21T00:00:00Z","data":{}},
            %s
          ]
        }
        """.formatted(validPanelEvent("forged"));

    mockMvc.perform(post("/activity")
            .header("X-User-Id", "real-user-2")
            .header("X-Correlation-Id", "corr-456")
            .header("traceparent", "00-abc-def-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.accepted").value(1))
        .andExpect(jsonPath("$.rejected.length()").value(7))
        .andExpect(jsonPath("$.rejected[0].reason").value("event must be a JSON object"))
        .andExpect(jsonPath("$.rejected[1].reason").value("event must be a JSON object"))
        .andExpect(jsonPath("$.rejected[2].reason").value("invalid eventId"))
        .andExpect(jsonPath("$.rejected[3].reason").value("unknown eventType"))
        .andExpect(jsonPath("$.rejected[4].reason").value("invalid occurredAt"))
        .andExpect(jsonPath("$.rejected[5].reason").value("data must be an object"))
        .andExpect(jsonPath("$.rejected[6].reason").value("invalid eventId"));

    verify(publisher).publish(eq("real-user-2"), anyString(), eq("corr-456"), eq("00-abc-def-01"));
  }

  private static String validPanelEvent(String actorId) {
    return """
        {"eventId":"55555555-5555-4555-8555-555555555502","eventType":"PanelOpened","schemaVersion":1,"occurredAt":"2026-12-21T00:00:00Z","actorId":"%s","data":{"panel":"expenses"}}
        """.formatted(actorId);
  }
}
