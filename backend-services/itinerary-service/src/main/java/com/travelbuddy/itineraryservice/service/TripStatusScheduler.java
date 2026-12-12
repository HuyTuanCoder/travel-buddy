package com.travelbuddy.itineraryservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs {@link TripStatusService} once when the service starts (so a service that was down at midnight
 * catches up) and then every hour. Hourly rather than daily because a trip's date starts at a different
 * moment in every timezone.
 */
@Component
public class TripStatusScheduler {

  private static final Logger log = LoggerFactory.getLogger(TripStatusScheduler.class);

  private final TripStatusService service;

  public TripStatusScheduler(TripStatusService service) {
    this.service = service;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void runAtStartup() {
    run();
  }

  // Runs on Spring's single scheduler thread. With two service instances both would run it at the same
  // time; that is safe only because advanceStatuses() is idempotent (both write the same status).
  @Scheduled(cron = "0 5 * * * *", zone = "UTC")
  public void run() {
    try {
      int changed = service.advanceStatuses();
      if (changed > 0) {
        log.info("[TripStatusScheduler] {} trip(s) changed status", changed);
      }
    } catch (RuntimeException e) {
      // A failed run must not kill the schedule: the next hour tries again
      log.error("[TripStatusScheduler] run failed", e);
    }
  }
}
