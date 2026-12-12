package com.travelbuddy.itineraryservice.directory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The HTTP client against a small real server standing in for user-service. */
class HttpUserDirectoryTest {

  private HttpServer server;
  // Handlers run on the server's own thread, so the lists they fill must be safe to read from the test thread
  private final List<String> requestBodies = new CopyOnWriteArrayList<>();
  private final List<String> requestQueries = new CopyOnWriteArrayList<>();
  private volatile int lookupStatus = 200;
  private volatile String lookupBody = "{\"id\":\"user-9\",\"displayName\":\"Alex\",\"email\":\"alex@example.com\"}";
  private volatile int batchStatus = 200;
  private volatile boolean batchHangs = false;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/users/lookup", exchange -> {
      requestQueries.add(exchange.getRequestURI().getRawQuery());
      reply(exchange, lookupStatus, lookupBody);
    });
    server.createContext("/users/batch", exchange -> {
      requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      if (batchHangs) {
        try {
          Thread.sleep(1500);
        } catch (InterruptedException ignored) {
          Thread.currentThread().interrupt();
        }
      }
      reply(exchange, batchStatus,
          "[{\"id\":\"user-1\",\"displayName\":\"Nhu\",\"email\":\"nhu@example.com\"}]");
    });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private HttpUserDirectory directory(long readTimeoutMs) {
    return new HttpUserDirectory("http://127.0.0.1:" + server.getAddress().getPort(), 500, readTimeoutMs);
  }

  @Test
  void findByEmailReturnsThePersonAndEncodesTheAddress() {
    Optional<UserDirectory.Person> person = directory(1000).findByEmail("alex+trip@example.com");

    assertEquals("user-9", person.orElseThrow().id());
    assertEquals("Alex", person.get().displayName());
    // A plus sign must not reach user-service as a space
    assertTrue(requestQueries.get(0).contains("alex%2Btrip%40example.com"), requestQueries.get(0));
  }

  @Test
  void findByEmailIsEmptyWhenUserServiceAnswers404() {
    lookupStatus = 404;
    lookupBody = "{\"error\":\"Not Found\",\"message\":\"No Travel Buddy account uses that email\"}";

    assertTrue(directory(1000).findByEmail("nobody@example.com").isEmpty());
  }

  @Test
  void findByEmailThrowsUnavailableOnAServerError() {
    lookupStatus = 500;
    lookupBody = "{\"error\":\"Internal Server Error\"}";

    assertThrows(UserDirectoryUnavailableException.class, () -> directory(1000).findByEmail("a@b.co"));
  }

  @Test
  void findByEmailThrowsUnavailableWhenNothingIsListening() {
    server.stop(0);

    assertThrows(UserDirectoryUnavailableException.class, () -> directory(1000).findByEmail("a@b.co"));
  }

  @Test
  void peopleByIdSendsEachIdOnceAndMapsTheAnswerById() {
    Map<String, UserDirectory.Person> people = directory(1000).peopleById(List.of("user-1", "user-1", "user-2"));

    assertEquals(1, requestBodies.size());
    assertEquals("{\"ids\":[\"user-1\",\"user-2\"]}", requestBodies.get(0));
    assertEquals("Nhu", people.get("user-1").displayName());
  }

  @Test
  void peopleByIdSplitsMoreThan100IdsIntoSeveralCalls() {
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < 230; i++) {
      ids.add("user-" + i);
    }

    directory(1000).peopleById(ids);

    assertEquals(3, requestBodies.size());
  }

  @Test
  void peopleByIdReturnsAnEmptyMapOnAnErrorStatus() {
    batchStatus = 503;

    assertTrue(directory(1000).peopleById(List.of("user-1")).isEmpty());
  }

  @Test
  void peopleByIdGivesUpOnASlowServerInsteadOfWaiting() {
    batchHangs = true;
    long started = System.nanoTime();

    Map<String, UserDirectory.Person> people = directory(200).peopleById(List.of("user-1"));

    assertTrue(people.isEmpty());
    assertTrue((System.nanoTime() - started) / 1_000_000 < 1200, "should time out near 200 ms, not wait for the reply");
  }

  @Test
  void peopleByIdOfNothingMakesNoCall() {
    assertTrue(directory(1000).peopleById(List.of()).isEmpty());
    assertEquals(0, requestBodies.size());
  }
}
