package travelbuddy.apigateway.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Component tests for {@link AiStreamController} verifying SSE chunk forwarding,
 * heartbeat comments, done termination, and upstream error handling via MockMvc.
 */
class AiStreamControllerTest {

  @SuppressWarnings("unchecked")
  @Test
  void streamChat_forwardsDataHeartbeatAndCompletesOnDone() throws Exception {
    HttpClient httpClient = mock(HttpClient.class);
    HttpResponse<InputStream> response = mock(HttpResponse.class);
    String sseBody = String.join("\n",
        "event: comment",
        ": heartbeat",
        "data: {\"type\":\"token\",\"content\":\"Hi\"}",
        "data: {\"type\":\"done\"}",
        "data: {\"type\":\"token\",\"content\":\"ignored-after-done\"}",
        ""
    );
    when(response.body()).thenReturn(
        new ByteArrayInputStream(sseBody.getBytes(StandardCharsets.UTF_8)));
    when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenReturn(response);

    // Execute inline on test thread so SseEmitter finishes deterministically before asyncDispatch
    AiStreamController controller = new AiStreamController(httpClient, Runnable::run);
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

    MvcResult mvcResult = mockMvc.perform(get("/api/v1/ai-stream/chat/trip-42/stream").header("X-User-Id", "user-1"))
        .andExpect(request().asyncStarted())
        .andReturn();

    MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
        .andReturn();

    String body = completed.getResponse().getContentAsString();
    assertTrue(body.contains(":heartbeat"));
    assertTrue(body.contains("\"content\":\"Hi\""));
    assertTrue(body.contains("\"type\":\"done\""));
    assertFalse(body.contains("ignored-after-done"));
  }

  @SuppressWarnings("unchecked")
  @Test
  void streamChat_forwardsTheValidatedUserIdUpstream() throws Exception {
    HttpClient httpClient = mock(HttpClient.class);
    HttpResponse<InputStream> response = mock(HttpResponse.class);
    when(response.body()).thenReturn(new ByteArrayInputStream("data: {\"type\":\"done\"}\n".getBytes(StandardCharsets.UTF_8)));
    ArgumentCaptor<HttpRequest> upstream = ArgumentCaptor.forClass(HttpRequest.class);
    when(httpClient.send(upstream.capture(), any(HttpResponse.BodyHandler.class))).thenReturn(response);

    AiStreamController controller = new AiStreamController(httpClient, Runnable::run);
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    MvcResult mvcResult = mockMvc.perform(get("/api/v1/ai-stream/chat/trip-7/stream").header("X-User-Id", "user-xyz"))
        .andExpect(request().asyncStarted())
        .andReturn();
    mockMvc.perform(asyncDispatch(mvcResult)).andExpect(status().isOk());

    assertEquals(java.util.Optional.of("user-xyz"), upstream.getValue().headers().firstValue("X-User-Id"));
  }

  @SuppressWarnings("unchecked")
  @Test
  void streamChat_completesCleanlyAtEofEvenWithoutDoneEvent() throws Exception {
    HttpClient httpClient = mock(HttpClient.class);
    HttpResponse<InputStream> response = mock(HttpResponse.class);
    when(response.body()).thenReturn(
        new ByteArrayInputStream("data: {\"type\":\"token\",\"content\":\"Only\"}\n"
            .getBytes(StandardCharsets.UTF_8)));
    when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenReturn(response);

    AiStreamController controller = new AiStreamController(httpClient, Runnable::run);
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

    MvcResult mvcResult = mockMvc.perform(get("/api/v1/ai-stream/chat/trip-55/stream").header("X-User-Id", "user-1"))
        .andExpect(request().asyncStarted())
        .andReturn();

    MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
        .andExpect(status().isOk())
        .andReturn();

    assertTrue(completed.getResponse().getContentAsString().contains("\"content\":\"Only\""));
  }

  @SuppressWarnings("unchecked")
  @Test
  void streamChat_completesWithErrorWhenUpstreamThrows() throws Exception {
    HttpClient httpClient = mock(HttpClient.class);
    when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .thenThrow(new IOException("FastAPI unreachable"));

    AtomicBoolean ran = new AtomicBoolean(false);
    AiStreamController controller = new AiStreamController(httpClient, task -> {
      ran.set(true);
      task.run();
    });
    MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

    MvcResult mvcResult = mockMvc.perform(get("/api/v1/ai-stream/chat/trip-99/stream").header("X-User-Id", "user-1"))
        .andExpect(request().asyncStarted())
        .andReturn();

    assertInstanceOf(IOException.class, mvcResult.getAsyncResult());
    assertThrows(IOException.class, () -> mockMvc.perform(asyncDispatch(mvcResult)));
    assertTrue(ran.get());
  }
}
