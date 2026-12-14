package com.travelbuddy.expenseservice.access;

import com.travelbuddy.expenseservice.exception.AccessDeniedException;
import com.travelbuddy.expenseservice.exception.NotFoundException;
import com.travelbuddy.expenseservice.exception.ServiceUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

/**
 * {@link TripAccess} over HTTP to itinerary-service. Money fails closed: if the answer cannot be had in time,
 * the request is refused with 503 rather than guessed.
 */
@Component
public class HttpTripAccess implements TripAccess {

  private record MembershipBody(TripRole role) {}

  private final RestClient client;

  public HttpTripAccess(@Value("${itinerary-service.base-url}") String baseUrl,
                        @Value("${itinerary-service.connect-timeout-ms:1000}") long connectTimeoutMs,
                        @Value("${itinerary-service.read-timeout-ms:2000}") long readTimeoutMs) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
        HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs)).build());
    factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
  }

  @Override
  public TripRole roleOf(UUID tripId, String userId) {
    try {
      MembershipBody body = client.get()
          .uri("/itineraries/{id}/membership", tripId)
          .header("X-User-Id", userId)
          .exchange((request, response) -> {
            int status = response.getStatusCode().value();
            if (status == 403) throw new AccessDeniedException("You are not a member of this trip");
            if (status == 404) throw new NotFoundException("Trip not found");
            if (status != 200) throw new ServiceUnavailableException("Trips service is not reachable");
            return response.bodyTo(MembershipBody.class);
          });
      if (body == null || body.role() == null) {
        throw new ServiceUnavailableException("Trips service is not reachable");
      }
      return body.role();
    } catch (RestClientException e) {
      // Connection refused, timeout, or an unreadable answer
      throw new ServiceUnavailableException("Trips service is not reachable");
    }
  }
}
