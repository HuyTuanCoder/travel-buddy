package travelbuddy.apigateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import travelbuddy.apigateway.util.JwtUtil;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import jakarta.servlet.http.HttpServletRequestWrapper;

@Component
public class AuthenticationFilter extends OncePerRequestFilter {

  // The only requests that may arrive without a token: signing in, signing up, and the container health check
  // (which answers only {"status":"UP"} or DOWN, with no details)
  private static final Set<String> OPEN_DOORS = Set.of("/auth/login", "/auth/register", "/actuator/health");

  // The SSE stream the browser opens for the AI chat of one trip
  private static final String STREAM_PATH = "^/api/v1/ai-stream/chat/[^/]+/stream$";

  private final JwtUtil jwtUtil;

  public AuthenticationFilter(JwtUtil jwtUtil) {
    this.jwtUtil = jwtUtil;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

    String path = request.getRequestURI();

    // 1. OPEN DOORS: only the exact paths above; any other /auth path needs a token like the rest
    if (OPEN_DOORS.contains(path)) {
      filterChain.doFilter(request, response);
      return;
    }

    // 2. FIND THE TOKEN: normally the Authorization header. The AI chat stream is read by the browser's
    // EventSource, which cannot set headers, so that one path may carry the token as ?token= instead.
    String token = bearerToken(request);
    if (token == null && path.matches(STREAM_PATH)) {
      token = request.getParameter("token");
    }
    if (token == null || token.isBlank()) {
      response.sendError(HttpStatus.UNAUTHORIZED.value(), "Missing or invalid Authorization header");
      return;
    }

    // 3. VALIDATE: check the signature and expiry
    String userId = null;
    String email = null;
    try {
      jwtUtil.validateToken(token);
      userId = jwtUtil.extractUserId(token);
      email = jwtUtil.extractEmail(token);
    } catch (Exception e) {
      // If expired or tampered with, kill the request right here
      response.sendError(HttpStatus.UNAUTHORIZED.value(), "Token is invalid or expired");
      return;
    }

    // 4. PASSED: Forward the request to the downstream microservice with X-User-Id and X-User-Email.
    // The email header is always set (empty when the token has none) so a client-sent copy never gets through.
    MutableHttpServletRequest mutableRequest = new MutableHttpServletRequest(request);
    mutableRequest.putHeader("X-User-Id", userId);
    mutableRequest.putHeader("X-User-Email", email == null ? "" : email);
    
    filterChain.doFilter(mutableRequest, response);
  }

  // The token from "Authorization: Bearer <token>", or null if the header is missing or not a Bearer one
  private static String bearerToken(HttpServletRequest request) {
    String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (authHeader == null || !authHeader.startsWith("Bearer ")) {
      return null;
    }
    return authHeader.substring(7);
  }

  private static class MutableHttpServletRequest extends HttpServletRequestWrapper {
    private final Map<String, String> customHeaders;

    public MutableHttpServletRequest(HttpServletRequest request) {
      super(request);
      // HTTP header lookup must be case-insensitive so lowercase client headers cannot bypass X-User-Id
      this.customHeaders = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    }

    public void putHeader(String name, String value) {
      this.customHeaders.put(name, value);
    }

    @Override
    public String getHeader(String name) {
      String headerValue = customHeaders.get(name);
      if (headerValue != null) {
        return headerValue;
      }
      return super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
      List<String> names = Collections.list(super.getHeaderNames());
      for (String customName : customHeaders.keySet()) {
        if (names.stream().noneMatch(customName::equalsIgnoreCase)) {
          names.add(customName);
        }
      }
      return Collections.enumeration(names);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
      String customHeaderValue = customHeaders.get(name);
      if (customHeaderValue != null) {
        return Collections.enumeration(Collections.singletonList(customHeaderValue));
      }
      return super.getHeaders(name);
    }
  }
}