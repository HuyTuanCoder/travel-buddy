package com.travelbuddy.analyticsservice.ingest;

import com.travelbuddy.analyticsservice.config.AnalyticsProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Per-user fixed-window rate limiter protecting {@code POST /activity} from runaway client loops.
 *
 * <p>Allows up to {@link #maxEventsPerWindow()} events per user per window. Synchronization is
 * scoped to each user's {@link Window} instance inside a {@link ConcurrentHashMap} so distinct
 * users never contend with one another, and expired entries are evicted periodically to keep
 * memory bounded.
 */
@Component
public class UserRateLimiter {

  public static final int MAX_EVENTS_PER_WINDOW = 100;
  private static final Duration DEFAULT_WINDOW_DURATION = Duration.ofMinutes(1);

  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
  private final AtomicReference<Instant> lastSweepAt;
  private final Clock clock;
  private final int maxEventsPerWindow;
  private final Duration windowDuration;

  @Autowired
  public UserRateLimiter(AnalyticsProperties properties) {
    this(
        Clock.systemUTC(),
        properties.getRateLimitMaxEvents(),
        Duration.ofSeconds(properties.getRateLimitWindowSeconds()));
  }

  public UserRateLimiter() {
    this(Clock.systemUTC(), MAX_EVENTS_PER_WINDOW, DEFAULT_WINDOW_DURATION);
  }

  UserRateLimiter(Clock clock) {
    this(clock, MAX_EVENTS_PER_WINDOW, DEFAULT_WINDOW_DURATION);
  }

  UserRateLimiter(Clock clock, int maxEventsPerWindow, Duration windowDuration) {
    this.clock = clock;
    this.maxEventsPerWindow = maxEventsPerWindow;
    this.windowDuration = windowDuration;
    this.lastSweepAt = new AtomicReference<>(Instant.now(clock));
  }

  /** Returns the configured maximum events allowed per window. */
  public int maxEventsPerWindow() {
    return maxEventsPerWindow;
  }

  /**
   * Attempts to reserve {@code eventCount} slots for {@code userId}.
   *
   * @return allowed decision or retry-after delay in whole seconds (&gt;= 1)
   */
  public Decision tryAcquire(String userId, int eventCount) {
    Instant now = Instant.now(clock);
    maybeEvictExpired(now);

    Window window = windows.computeIfAbsent(userId, ignored -> new Window(now));
    // Lock strictly per user window so concurrent batches from the same user cannot exceed the quota.
    synchronized (window) {
      if (!now.isBefore(window.windowStart.plus(windowDuration))) {
        window.windowStart = now;
        window.count = 0;
      }
      if (window.count + eventCount > maxEventsPerWindow) {
        long millisLeft = Duration.between(now, window.windowStart.plus(windowDuration)).toMillis();
        long retryAfterSeconds = Math.max(1L, (millisLeft + 999L) / 1_000L);
        return Decision.reject(retryAfterSeconds);
      }
      window.count += eventCount;
      return Decision.allow();
    }
  }

  /** Removes all windows whose expiry timestamp is at or before {@code now}. */
  void evictExpired(Instant now) {
    for (String key : windows.keySet()) {
      // computeIfPresent acquires the bin lock before checking synchronized(window), preventing
      // removal of a window that another thread is actively incrementing.
      windows.computeIfPresent(key, (ignored, window) -> {
        synchronized (window) {
          return !now.isBefore(window.windowStart.plus(windowDuration)) ? null : window;
        }
      });
    }
  }

  int activeUserCount() {
    return windows.size();
  }

  private void maybeEvictExpired(Instant now) {
    Instant previous = lastSweepAt.get();
    if (!now.isBefore(previous.plus(windowDuration)) && lastSweepAt.compareAndSet(previous, now)) {
      evictExpired(now);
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
