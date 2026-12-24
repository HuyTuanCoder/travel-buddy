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

  @Test
  void evictsExpiredWindowsWithoutDroppingActiveEntries() {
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
    for (int i = 0; i < 10; i++) {
      assertThat(limiter.tryAcquire("old-" + i, 50).allowed()).isTrue();
    }
    assertThat(limiter.activeUserCount()).isEqualTo(10);

    now.set(now.get().plusSeconds(45));
    assertThat(limiter.tryAcquire("active-user", 80).allowed()).isTrue();

    // At t=61s, the 10 old windows are expired and swept while active-user (started at t=45s) remains.
    now.set(Instant.parse("2026-12-21T00:01:01Z"));
    assertThat(limiter.tryAcquire("new-user", 1).allowed()).isTrue();
    assertThat(limiter.activeUserCount()).isEqualTo(2);
    assertThat(limiter.tryAcquire("active-user", 21).allowed()).isFalse();
  }
}
