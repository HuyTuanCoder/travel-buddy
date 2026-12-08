package travelbuddy.apigateway.util;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.Key;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for {@link JwtUtil} covering valid token parsing, boundary expiration,
 * and tampered/malformed signature rejection.
 */
class JwtUtilTest {

  private static final String SECRET_BASE64 =
      "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
  private static final String OTHER_SECRET_BASE64 =
      "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

  private JwtUtil jwtUtil;

  @BeforeEach
  void setUp() {
    jwtUtil = new JwtUtil();
    ReflectionTestUtils.setField(jwtUtil, "secretKey", SECRET_BASE64);
  }

  private String signToken(String subject, String secretBase64, long offsetMillis) {
    Key key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretBase64));
    long now = System.currentTimeMillis();
    return Jwts.builder()
        .setSubject(subject)
        .setIssuedAt(new Date(now - 60_000L))
        .setExpiration(new Date(now + offsetMillis))
        .signWith(key, SignatureAlgorithm.HS256)
        .compact();
  }

  @Test
  void validateAndExtractUserId_succeedsForValidToken() {
    String token = signToken("user-uuid-123", SECRET_BASE64, 60_000L);

    assertDoesNotThrow(() -> jwtUtil.validateToken(token));
    assertEquals("user-uuid-123", jwtUtil.extractUserId(token));
  }

  @Test
  void validateToken_rejectsExpiredTokenAtBoundary() {
    String expiredToken = signToken("user-uuid-123", SECRET_BASE64, -1_000L);

    assertThrows(JwtException.class, () -> jwtUtil.validateToken(expiredToken));
  }

  @Test
  void validateToken_rejectsWrongSigningSecret() {
    String forgedToken = signToken("user-uuid-123", OTHER_SECRET_BASE64, 60_000L);

    assertThrows(JwtException.class, () -> jwtUtil.validateToken(forgedToken));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "not-a-jwt", "a.b.c", "eyJhbGciOiJIUzI1NiJ9.e30.invalidsig"})
  void validateToken_rejectsMalformedTokens(String malformedToken) {
    assertThrows(RuntimeException.class, () -> jwtUtil.validateToken(malformedToken));
  }
}
