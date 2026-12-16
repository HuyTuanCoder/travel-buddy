package travelbuddy.apigateway.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import travelbuddy.apigateway.util.JwtUtil;

import java.io.IOException;
import java.security.Key;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AuthenticationFilter} verifying MC/DC coverage on public-route
 * and Bearer-header gates, plus case-insensitive X-User-Id anti-spoofing.
 */
class AuthenticationFilterTest {

  private static final String SECRET_BASE64 =
      "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private AuthenticationFilter filter;

  @BeforeEach
  void setUp() {
    JwtUtil jwtUtil = new JwtUtil();
    ReflectionTestUtils.setField(jwtUtil, "secretKey", SECRET_BASE64);
    filter = new AuthenticationFilter(jwtUtil);
  }

  private String validToken(String userId, long offsetMillis) {
    Key key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_BASE64));
    long now = System.currentTimeMillis();
    return Jwts.builder()
        .setSubject(userId)
        .setIssuedAt(new Date(now - 10_000L))
        .setExpiration(new Date(now + offsetMillis))
        .signWith(key, SignatureAlgorithm.HS256)
        .compact();
  }

  private String tokenWithEmail(String userId, String email) {
    Key key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_BASE64));
    long now = System.currentTimeMillis();
    return Jwts.builder()
        .setSubject(userId)
        .claim("email", email)
        .setIssuedAt(new Date(now - 10_000L))
        .setExpiration(new Date(now + 60_000L))
        .signWith(key, SignatureAlgorithm.HS256)
        .compact();
  }

  @Test
  void doFilter_forwardsTheEmailFromTheTokenAndReplacesASpoofedCopy() throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users/me");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + tokenWithEmail("user-1", "nhu@example.com"));
    request.addHeader("x-user-email", "attacker@example.com");
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, new MockHttpServletResponse(), chain);

    HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
    assertEquals("nhu@example.com", forwarded.getHeader("X-User-Email"));
    assertEquals(List.of("nhu@example.com"), Collections.list(forwarded.getHeaders("x-user-email")));
  }

  @Test
  void doFilter_sendsAnEmptyEmailWhenTheTokenHasNoneInsteadOfTheClientsCopy() throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users/me");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("user-1", 60_000L));
    request.addHeader("X-User-Email", "attacker@example.com");
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, new MockHttpServletResponse(), chain);

    assertEquals("", ((HttpServletRequest) chain.getRequest()).getHeader("X-User-Email"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/auth/login",
      "/auth/register",
      "/actuator/health"
  })
  void doFilter_allowsOpenDoorsWithoutAuthorizationHeader(String openPath)
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", openPath);
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertNotNull(chain.getRequest());
    assertEquals(HttpStatus.OK.value(), response.getStatus());
  }

  // Every /auth path used to skip the token; only login and register still do
  @ParameterizedTest
  @ValueSource(strings = {"/auth", "/authx", "/auth/", "/auth/me", "/auth/login/extra", "/auth/register/"})
  void doFilter_asksAnyOtherAuthPathForAToken(String path) throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
    assertNull(chain.getRequest());
  }

  @ParameterizedTest
  @ValueSource(strings = {"/ai/chat/trip-1/stream", "/api/v1/ai-stream/chat/trip-1/stream"})
  void doFilter_noLongerLeavesTheAiStreamOpen(String streamPath) throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", streamPath);
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
    assertNull(chain.getRequest());
  }

  @Test
  void doFilter_acceptsTheTokenAsAQueryParameterOnTheBrowserStreamPathOnly()
      throws ServletException, IOException {
    String token = validToken("stream-user", 60_000L);

    MockHttpServletRequest stream = new MockHttpServletRequest("GET", "/api/v1/ai-stream/chat/trip-1/stream");
    stream.setParameter("token", token);
    MockFilterChain streamChain = new MockFilterChain();
    filter.doFilter(stream, new MockHttpServletResponse(), streamChain);
    assertEquals("stream-user", ((HttpServletRequest) streamChain.getRequest()).getHeader("X-User-Id"));

    // Anywhere else a token in the URL is not a credential
    MockHttpServletRequest other = new MockHttpServletRequest("GET", "/itineraries");
    other.setParameter("token", token);
    MockHttpServletResponse otherResponse = new MockHttpServletResponse();
    MockFilterChain otherChain = new MockFilterChain();
    filter.doFilter(other, otherResponse, otherChain);
    assertEquals(HttpStatus.UNAUTHORIZED.value(), otherResponse.getStatus());
    assertNull(otherChain.getRequest());
  }

  @Test
  void doFilter_rejectsAnInvalidQueryTokenOnTheStreamPath() throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ai-stream/chat/trip-1/stream");
    request.setParameter("token", "not-a-jwt");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
    assertNull(chain.getRequest());
  }

  @ParameterizedTest
  @CsvSource(nullValues = "NULL", value = {
      "NULL",
      "''",
      "'Basic dXNlcjpwYXNz'",
      "'Bearer '"
  })
  void doFilter_rejectsMissingOrNonBearerAuthorizationHeader(String authHeader)
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    if (authHeader != null) {
      request.addHeader(HttpHeaders.AUTHORIZATION, authHeader);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertNull(chain.getRequest());
    assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
  }

  @Test
  void doFilter_rejectsExpiredBearerToken() throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("user-1", -5_000L));
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertNull(chain.getRequest());
    assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
  }

  @Test
  void doFilter_overwritesSpoofedUserIdHeaderCaseInsensitively()
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("real-user-123", 60_000L));
    // Simulate a client trying to spoof X-User-Id with lowercase casing plus an unrelated header
    request.addHeader("x-user-id", "spoofed-admin");
    request.addHeader("X-Custom", "keep-me");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
    assertNotNull(forwarded);
    assertEquals("real-user-123", forwarded.getHeader("X-User-Id"));
    assertEquals("real-user-123", forwarded.getHeader("x-user-id"));
    assertEquals("keep-me", forwarded.getHeader("X-Custom"));
    assertEquals(List.of("real-user-123"), Collections.list(forwarded.getHeaders("x-user-id")));
    assertEquals(List.of("keep-me"), Collections.list(forwarded.getHeaders("X-Custom")));
    List<String> headerNames = Collections.list(forwarded.getHeaderNames());
    assertEquals(1, headerNames.stream().filter("X-User-Id"::equalsIgnoreCase).count());
  }

  @Test
  void doFilter_addsUserIdHeaderNameWhenAbsentFromOriginalRequest()
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("user-abc", 60_000L));
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
    assertNotNull(forwarded);
    List<String> headerNames = Collections.list(forwarded.getHeaderNames());
    assertTrue(headerNames.contains("X-User-Id"));
  }

  @Test
  void doFilter_invokesValidateTokenBeforeExtractingUserId() throws ServletException, IOException {
    JwtUtil mockJwtUtil = mock(JwtUtil.class);
    when(mockJwtUtil.extractUserId("signed-tok")).thenReturn("u-1");
    AuthenticationFilter mockBackedFilter = new AuthenticationFilter(mockJwtUtil);

    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer signed-tok");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    mockBackedFilter.doFilter(request, response, chain);

    verify(mockJwtUtil).validateToken("signed-tok");
    assertEquals(HttpStatus.OK.value(), response.getStatus());
  }
}
