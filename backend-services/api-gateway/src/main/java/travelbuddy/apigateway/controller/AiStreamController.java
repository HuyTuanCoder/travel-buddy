package travelbuddy.apigateway.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@RestController
public class AiStreamController {

    private static final Logger log = LoggerFactory.getLogger(AiStreamController.class);

    private final HttpClient httpClient;
    private final Executor executor;

    /**
     * Default Spring-managed constructor configuring an HTTP/1.1 client and cached thread pool
     * for non-blocking SSE stream forwarding.
     */
    @Autowired
    public AiStreamController() {
        this(
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(),
            Executors.newCachedThreadPool()
        );
    }

    /**
     * Package-private constructor for deterministic unit testing with a stubbed {@link HttpClient}
     * and synchronous {@link Executor}.
     *
     * @param httpClient HTTP client used to connect to upstream FastAPI SSE endpoints.
     * @param executor   Executor running the blocking SSE read loop off the servlet thread.
     */
    AiStreamController(HttpClient httpClient, Executor executor) {
        this.httpClient = httpClient;
        this.executor = executor;
    }

    // Use a unique prefix to bypass the spring-cloud-gateway-mvc catch-all route for /ai/**
    @GetMapping(value = "/api/v1/ai-stream/chat/{tripId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@PathVariable("tripId") String tripId,
                                 @RequestHeader("X-User-Id") String userId) {
        log.debug("Gateway: Received request for SSE stream: {}", tripId);
        
        // 10 minutes timeout
        SseEmitter emitter = new SseEmitter(600000L);
        
        // Offload blocking stream read onto the executor so the servlet thread returns SseEmitter immediately
        executor.execute(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("http://ai-agent-fastapi:8007/ai/chat/" + tripId + "/stream"))
                        // Identity comes from the validated token (AuthenticationFilter), never from the client
                        .header("X-User-Id", userId)
                        .GET()
                        .build();

                log.debug("Gateway: Proxying SSE to FastAPI...");
                HttpResponse<java.io.InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("data: ")) {
                            String payload = line.substring(6);
                            log.debug("Gateway: Forwarding chunk: {}", payload);
                            emitter.send(payload);
                            
                            // Check if this is the final token indicating completion
                            if (payload.contains("\"type\": \"done\"") || payload.contains("\"type\":\"done\"")) {
                                log.debug("Gateway: Received done event, completing emitter");
                                break;
                            }
                        } else if (line.startsWith(": heartbeat")) {
                            emitter.send(SseEmitter.event().comment("heartbeat"));
                        }
                    }
                }
                emitter.complete();
            } catch (Exception e) {
                log.error("Gateway: SSE Stream Error: {}", e.getMessage());
                emitter.completeWithError(e);
            }
        });

        emitter.onCompletion(() -> log.debug("Gateway: SSE Emitter completed"));
        emitter.onTimeout(() -> log.warn("Gateway: SSE Emitter timed out"));
        emitter.onError(e -> log.error("Gateway: SSE Emitter error: {}", e.getMessage()));

        return emitter;
    }
}
