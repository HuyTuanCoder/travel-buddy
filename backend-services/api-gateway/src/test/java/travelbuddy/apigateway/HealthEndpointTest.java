package travelbuddy.apigateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

/**
 * The container health check calls /actuator/health without a token.
 * It must answer, reveal nothing beyond the status, and not open any other actuator endpoint.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HealthEndpointTest {

  @Autowired
  private Environment environment;

  private final HttpClient client = HttpClient.newHttpClient();

  @Test
  void healthAnswersWithoutATokenAndShowsOnlyTheStatus() throws Exception {
    HttpResponse<String> response = get("/actuator/health");

    assertEquals(200, response.statusCode());
    assertTrue(response.body().contains("\"status\":\"UP\""), response.body());
    // No per-check details (disk, ping, ...) leak to callers without a token
    assertFalse(response.body().contains("components"), response.body());
    assertFalse(response.body().contains("details"), response.body());
  }

  @Test
  void otherActuatorPathsStillNeedAToken() throws Exception {
    assertEquals(401, get("/actuator").statusCode());
    assertEquals(401, get("/actuator/env").statusCode());
    assertEquals(401, get("/actuator/health/diskSpace").statusCode());
  }

  private HttpResponse<String> get(String path) throws Exception {
    String port = environment.getRequiredProperty("local.server.port");
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }
}
