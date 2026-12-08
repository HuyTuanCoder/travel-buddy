package com.travelbuddy.locationservice.client;

import com.travelbuddy.locationservice.exception.GooglePlacesApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Unit tests for {@link GooglePlacesClient} using {@link MockRestServiceServer}
 * to verify JSON parsing and error handling without network calls.
 */
class GooglePlacesClientTest {

  private MockRestServiceServer mockServer;
  private GooglePlacesClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    mockServer = MockRestServiceServer.bindTo(builder).build();
    client = new GooglePlacesClient("test-api-key", builder);
  }

  @Test
  void fetchPlaceDetails_parsesFullPayloadCleanly() {
    String json = """
        {
          "status": "OK",
          "result": {
            "name": "Fushimi Inari Taisha",
            "formatted_address": "68 Fukakusa Yabunouchicho, Kyoto",
            "geometry": { "location": { "lat": 34.9671, "lng": 135.7727 } },
            "photos": [{ "photo_reference": "photo-ref-1" }],
            "types": ["tourist_attraction", "place_of_worship"]
          }
        }
        """;

    mockServer.expect(requestTo(containsString("place_id=ChIJ-kyoto")))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

    GooglePlacesClient.PlaceDetailsResult result = client.fetchPlaceDetails("ChIJ-kyoto");

    assertEquals("Fushimi Inari Taisha", result.getName());
    assertEquals("68 Fukakusa Yabunouchicho, Kyoto", result.getFormattedAddress());
    assertEquals(34.9671, result.getLatitude(), 0.0001);
    assertEquals(135.7727, result.getLongitude(), 0.0001);
    assertEquals("photo-ref-1", result.getPhotoReference());
    assertEquals("tourist_attraction,place_of_worship", result.getPlaceTypes());
    mockServer.verify();
  }

  @Test
  void fetchPlaceDetails_handlesMissingPhotosAndTypesWithoutNullPointer() {
    String json = """
        {
          "status": "OK",
          "result": {
            "name": "Local Park",
            "formatted_address": "10 Main St",
            "geometry": { "location": { "lat": 10.5, "lng": 20.5 } }
          }
        }
        """;

    mockServer.expect(requestTo(containsString("place_id=ChIJ-minimal")))
        .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

    GooglePlacesClient.PlaceDetailsResult result = client.fetchPlaceDetails("ChIJ-minimal");

    assertEquals("Local Park", result.getName());
    assertNull(result.getPhotoReference());
    assertNull(result.getPlaceTypes());
    mockServer.verify();
  }

  @ParameterizedTest
  @ValueSource(strings = {"ZERO_RESULTS", "REQUEST_DENIED", "INVALID_REQUEST"})
  void fetchPlaceDetails_throwsOnNonOkGoogleStatus(String googleStatus) {
    String json = String.format("{\"status\":\"%s\"}", googleStatus);

    mockServer.expect(requestTo(containsString("place_id=ChIJ-bad")))
        .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

    assertThrows(GooglePlacesApiException.class, () -> client.fetchPlaceDetails("ChIJ-bad"));
    mockServer.verify();
  }

  @Test
  void fetchPlaceDetails_throwsOnMalformedJson() {
    mockServer.expect(requestTo(containsString("place_id=ChIJ-corrupt")))
        .andRespond(withSuccess("{not-json", MediaType.APPLICATION_JSON));

    assertThrows(GooglePlacesApiException.class, () -> client.fetchPlaceDetails("ChIJ-corrupt"));
    mockServer.verify();
  }

  @Test
  void fetchPlaceDetails_throwsOnUpstreamServerError() {
    mockServer.expect(requestTo(containsString("place_id=ChIJ-500")))
        .andRespond(withServerError());

    assertThrows(RuntimeException.class, () -> client.fetchPlaceDetails("ChIJ-500"));
    mockServer.verify();
  }
}
