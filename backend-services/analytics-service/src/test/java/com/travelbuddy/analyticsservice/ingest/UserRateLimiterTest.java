package com.travelbuddy.analyticsservice.ingest;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link UserRateLimiter} resets per-user quotas when the 60-second window rolls over and
 * isolates limits per user.
 */
class UserRateLimiterTest {

  @Test
  void resetsQuotaAfterWindowExpiresAndReportsRetryAfter() {
    AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-21T00:00:00Z"));
    Clock mutableClock = new Clock() {
      @Override
      public ZoneId getZone() {
        return ZoneOffset.UTC;
      }

      @Override
      public Clock withZone(ZoneId zone) {
        return this;
      }

      @Override
      public Instant instant() {
        return now.get();
      }
    };

    UserRateLimiter limiter = new UserRateLimiter(mutableClock);

    assertThat(limiter.tryAcquire("u1", 100).allowed()).isTrue();
    UserRateLimiter.Decision rejected = limiter.tryAcquire("u1", 1);
    assertThat(rejected.allowed()).isFalse();
    assertThat(rejected.retryAfterSeconds()).isBetween(1L, 60L);

    // Other users remain unaffected.
    assertThat(limiter.tryAcquire("u2", 1).allowed()).isTrue();

    // Advancing past the 60-second window resets the counter.
    now.set(now.get().plusSeconds(61));
    assertThat(limiter.tryAcquire("u1", 100).allowed()).isTrue();
  }
}
