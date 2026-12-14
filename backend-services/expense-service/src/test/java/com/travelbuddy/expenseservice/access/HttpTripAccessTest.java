package com.travelbuddy.expenseservice.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.travelbuddy.expenseservice.exception.AccessDeniedException;
import com.travelbuddy.expenseservice.exception.NotFoundException;
import com.travelbuddy.expenseservice.exception.ServiceUnavailableException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The HTTP client against a small real server standing in for itinerary-service. */
class HttpTripAccessTest {

  private static final UUID TRIP = UUID.randomUUID();

  private HttpServer server;
  // The handler runs on the server's own thread
  private final List<String> userHeaders = new CopyOnWriteArrayList<>();
  private volatile int status = 200;
  private volatile String body = "{\"role\":\"EDITOR\"}";
  private volatile boolean hangs = false;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/itineraries/" + TRIP + "/membership", exchange -> {
      userHeaders.add(exchange.getRequestHeaders().getFirst("X-User-Id"));
      if (hangs) {
        try {
          Thread.sleep(1500);
        } catch (InterruptedException ignored) {
          Thread.currentThread().interrupt();
        }
      }
      reply(exchange, status, body);
    });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private static void reply(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private HttpTripAccess access(long readTimeoutMs) {
    return new HttpTripAccess("http://127.0.0.1:" + server.getAddress().getPort(), 500, readTimeoutMs);
  }

  @Test
  void readsTheRoleAndForwardsTheUser() {
    assertEquals(TripRole.EDITOR, access(1000).roleOf(TRIP, "user-7"));
    assertEquals(List.of("user-7"), userHeaders);
  }

  @Test
  void passesForbiddenAndNotFoundThrough() {
    status = 403;
    assertThrows(AccessDeniedException.class, () -> access(1000).roleOf(TRIP, "u"));
    status = 404;
    assertThrows(NotFoundException.class, () -> access(1000).roleOf(TRIP, "u"));
  }

  @Test
  void anyOtherAnswerMeansUnavailable() {
    status = 500;
    assertThrows(ServiceUnavailableException.class, () -> access(1000).roleOf(TRIP, "u"));
    status = 200;
    body = "{}";
    assertThrows(ServiceUnavailableException.class, () -> access(1000).roleOf(TRIP, "u"));
    body = "not json";
    assertThrows(ServiceUnavailableException.class, () -> access(1000).roleOf(TRIP, "u"));
  }

  @Test
  void aSlowAnswerIsUnavailableNotAGuess() {
    hangs = true;
    assertThrows(ServiceUnavailableException.class, () -> access(200).roleOf(TRIP, "u"));
  }

  @Test
  void aServerThatIsDownIsUnavailable() {
    HttpTripAccess dead = new HttpTripAccess("http://127.0.0.1:1", 200, 200);
    assertThrows(ServiceUnavailableException.class, () -> dead.roleOf(TRIP, "u"));
  }
}
