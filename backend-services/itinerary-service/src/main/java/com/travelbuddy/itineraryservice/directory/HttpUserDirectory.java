package com.travelbuddy.itineraryservice.directory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@link UserDirectory} over HTTP to user-service. Both timeouts are short on purpose: a trip page must not
 * wait on a slow profile service just to print names.
 */
@Component
public class HttpUserDirectory implements UserDirectory {

  private static final Logger log = LoggerFactory.getLogger(HttpUserDirectory.class);
  private static final int MAX_IDS_PER_CALL = 100;

  private final RestClient client;

  public HttpUserDirectory(@Value("${user-service.base-url}") String baseUrl,
                           @Value("${user-service.connect-timeout-ms:1000}") long connectTimeoutMs,
                           @Value("${user-service.read-timeout-ms:2000}") long readTimeoutMs) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
        HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs)).build());
    factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
  }

  @Override
  public Optional<Person> findByEmail(String email) {
    try {
      Person person = client.get()
          // A template variable is encoded strictly: a "+" in an address must not reach user-service as a space
          .uri("/users/lookup?email={email}", email)
          .retrieve()
          // 404 means "no such account"; any other error status is a real failure
          .onStatus(status -> status.value() == 404, (request, response) -> { })
          .body(Person.class);
      return Optional.ofNullable(person).filter(p -> p.id() != null);
    } catch (RestClientException e) {
      throw new UserDirectoryUnavailableException("user-service lookup failed", e);
    }
  }

  @Override
  public Map<String, Person> peopleById(Collection<String> ids) {
    List<String> wanted = new LinkedHashSet<>(ids).stream().toList();
    Map<String, Person> people = new HashMap<>();
    for (int from = 0; from < wanted.size(); from += MAX_IDS_PER_CALL) {
      List<String> chunk = wanted.subList(from, Math.min(from + MAX_IDS_PER_CALL, wanted.size()));
      try {
        List<Person> found = client.post()
            .uri("/users/batch")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("ids", chunk))
            .retrieve()
            .body(new org.springframework.core.ParameterizedTypeReference<List<Person>>() { });
        if (found != null) {
          found.forEach(p -> people.put(p.id(), p));
        }
      } catch (RestClientException e) {
        // Names are a nicety: the page shows ids for whoever could not be resolved
        log.warn("[UserDirectory] batch lookup failed, continuing without names: {}", e.getMessage());
      }
    }
    return people;
  }
}
