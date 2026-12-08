package travelbuddy.authservice.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import travelbuddy.authservice.model.Credential;

import java.security.Key;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Unit tests for {@link JwtService} verifying subject UUID, custom claims, and 30-day TTL.
 */
class JwtServiceTest {

  private static final String SECRET_BASE64 =
      "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
  private static final long THIRTY_DAYS_MS = 1000L * 60 * 60 * 24 * 30;

  private JwtService jwtService;

  @BeforeEach
  void setUp() {
    jwtService = new JwtService();
    ReflectionTestUtils.setField(jwtService, "secretKey", SECRET_BASE64);
  }

  @Test
  void generateToken_embedsSubjectEmailRoleAndThirtyDayExpiry() {
    UUID userId = UUID.randomUUID();
    Credential credential = new Credential();
    credential.setId(userId);
    credential.setEmail("traveler@purdue.edu");
    credential.setRole("ROLE_USER");

    String token = jwtService.generateToken(credential);

    Key key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_BASE64));
    Claims claims = Jwts.parserBuilder()
        .setSigningKey(key)
        .build()
        .parseClaimsJws(token)
        .getBody();

    assertEquals(userId.toString(), claims.getSubject());
    assertEquals("traveler@purdue.edu", claims.get("email", String.class));
    assertEquals("ROLE_USER", claims.get("role", String.class));
    assertNotNull(claims.getIssuedAt());
    assertNotNull(claims.getExpiration());
    long ttlMs = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
    assertEquals(THIRTY_DAYS_MS, ttlMs);
  }
}
