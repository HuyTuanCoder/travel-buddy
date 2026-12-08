package travelbuddy.apigateway.filter;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link CorrelationIdFilter} verifying UUID generation, header preservation,
 * and MDC cleanup even when downstream filters throw.
 */
class CorrelationIdFilterTest {

  private final CorrelationIdFilter filter = new CorrelationIdFilter();

  @Test
  void doFilter_generatesUuidWhenMissingOrEmptyAndPassesOtherHeadersThrough()
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "");
    request.addHeader("X-Other", "val");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
    assertNotNull(forwarded);
    String correlationId = forwarded.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
    assertNotNull(correlationId);
    assertDoesNotThrow(() -> UUID.fromString(correlationId));
    assertEquals("val", forwarded.getHeader("X-Other"));
    assertEquals(List.of("val"), Collections.list(forwarded.getHeaders("X-Other")));
    assertEquals(List.of(correlationId),
        Collections.list(forwarded.getHeaders("x-correlation-id")));
    assertTrue(Collections.list(forwarded.getHeaderNames()).stream()
        .anyMatch(CorrelationIdFilter.CORRELATION_ID_HEADER::equalsIgnoreCase));
    assertNull(MDC.get("correlationId"));
  }

  @Test
  void doFilter_appendsCorrelationIdHeaderNameWhenHeaderAbsent()
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader("X-Other", "val");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
    assertNotNull(forwarded);
    List<String> headerNames = Collections.list(forwarded.getHeaderNames());
    assertTrue(headerNames.contains("X-Other"));
    assertTrue(headerNames.contains(CorrelationIdFilter.CORRELATION_ID_HEADER));
  }

  @Test
  void doFilter_preservesExistingCorrelationIdAndClearsMdcOnException() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/itineraries");
    request.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "trace-abc-999");
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThrows(ServletException.class, () ->
        filter.doFilter(request, response, (req, res) -> {
          HttpServletRequest wrapped = (HttpServletRequest) req;
          assertEquals("trace-abc-999", wrapped.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER));
          assertEquals(1, Collections.list(wrapped.getHeaderNames()).stream()
              .filter(CorrelationIdFilter.CORRELATION_ID_HEADER::equalsIgnoreCase).count());
          assertEquals("trace-abc-999", MDC.get("correlationId"));
          throw new ServletException("downstream failure");
        })
    );

    assertNull(MDC.get("correlationId"));
  }
}
