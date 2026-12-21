package com.travelbuddy.analyticsservice.ingest;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-user fixed-window rate limiter protecting {@code POST /activity} from runaway client loops.
 *
 * <p>Allows up to {@value #MAX_EVENTS_PER_WINDOW} events per user per minute. Synchronization is
 * scoped to each user's {@link Window} instance inside a {@link ConcurrentHashMap} so distinct
 * users never contend with one another.
 */
@Component
public class UserRateLimiter {

  public static final int MAX_EVENTS_PER_WINDOW = 100;
  private static final Duration WINDOW_DURATION = Duration.ofMinutes(1);

  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
  private final Clock clock;

  public UserRateLimiter() {
    this(Clock.systemUTC());
  }

  UserRateLimiter(Clock clock) {
    this.clock = clock;
  }

  /**
   * Attempts to reserve {@code eventCount} slots for {@code userId}.
   *
   * @return allowed decision or retry-after delay in whole seconds (&gt;= 1)
   */
  public Decision tryAcquire(String userId, int eventCount) {
    Instant now = Instant.now(clock);
    Window window = windows.computeIfAbsent(userId, ignored -> new Window(now));
    // Lock strictly per user window so concurrent batches from the same user cannot exceed 100/min.
    synchronized (window) {
      if (!now.isBefore(window.windowStart.plus(WINDOW_DURATION))) {
        window.windowStart = now;
        window.count = 0;
      }
      if (window.count + eventCount > MAX_EVENTS_PER_WINDOW) {
        long millisLeft = Duration.between(now, window.windowStart.plus(WINDOW_DURATION)).toMillis();
        long retryAfterSeconds = Math.max(1L, (millisLeft + 999L) / 1_000L);
        return Decision.reject(retryAfterSeconds);
      }
      window.count += eventCount;
      return Decision.allow();
    }
  }

  private static final class Window {
    private Instant windowStart;
    private int count;

    private Window(Instant windowStart) {
      this.windowStart = windowStart;
    }
  }

  /** Result of a rate-limit check. */
  public record Decision(boolean allowed, long retryAfterSeconds) {
    static Decision allow() {
      return new Decision(true, 0);
    }

    static Decision reject(long retryAfterSeconds) {
      return new Decision(false, retryAfterSeconds);
    }
  }
}
