package com.travelbuddy.analyticsservice.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Propagates {@code X-Correlation-Id} into SLF4J MDC and the HTTP response so every log line
 * emitted while handling a request can be traced back to the gateway.
 */
@Component
public class CorrelationIdFilter extends OncePerRequestFilter {

  @Override
  protected void doFilterInternal(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain filterChain) throws ServletException, IOException {

    String correlationId = request.getHeader(AnalyticsConstants.CORRELATION_ID_HEADER);
    if (correlationId == null || correlationId.isEmpty()) {
      correlationId = UUID.randomUUID().toString();
    }

    // MDC is thread-local per servlet worker thread; always clear in finally before returning to the pool.
    MDC.put(AnalyticsConstants.CORRELATION_ID_KEY, correlationId);
    response.setHeader(AnalyticsConstants.CORRELATION_ID_HEADER, correlationId);

    try {
      filterChain.doFilter(request, response);
    } finally {
      MDC.remove(AnalyticsConstants.CORRELATION_ID_KEY);
    }
  }
}
