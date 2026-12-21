package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.metrics.AnalyticsMetrics;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import com.travelbuddy.analyticsservice.repository.AnalyticsRepository.TripLifecycleRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Projects accepted analytics events into {@code trip_lifecycle} and {@code user_day_activity}.
 *
 * <p>Must be called strictly inside the same DB transaction as raw event insertion and only when
 * the raw insert returned {@code 1} (new event). Enforces per-trip {@code seq} ordering when
 * {@code seq} is supplied: stale events ({@code seq <= last_seq}) do not overwrite state, and
 * gaps ({@code seq > last_seq + 1}) increment {@link #sequenceGapCount()}.
 */
@Service
public class FactProjector {

  private static final Logger log = LoggerFactory.getLogger(FactProjector.class);

  private final AnalyticsRepository repository;
  private final AnalyticsMetrics metrics;
  // Updated from concurrent consumer threads; AtomicLong keeps gap counting lock-free and race-free.
  private final AtomicLong sequenceGaps = new AtomicLong();

  public FactProjector(AnalyticsRepository repository, AnalyticsMetrics metrics) {
    this.repository = repository;
    this.metrics = metrics;
  }

  /**
   * Updates clean fact tables for a newly inserted event.
   *
   * @param eventType          validated event type (e.g. {@code TripCreated}, {@code StopAdded})
   * @param tripId             trip UUID when event belongs to a trip (nullable)
   * @param actorRef           pseudonymous actor reference (nullable)
   * @param seq                per-trip monotonic sequence number stamped by the producer (nullable)
   * @param occurredAtAdjusted clock-adjusted event timestamp used for milestones and UTC day buckets
   * @param hasSession         true when the event carries a browser {@code sessionId}
   * @param projectedData      allow-listed payload safe for analytics projection
   */
  public void apply(
      String eventType,
      UUID tripId,
      UUID actorRef,
      Long seq,
      Instant occurredAtAdjusted,
      boolean hasSession,
      JsonNode projectedData) {
    if (actorRef != null) {
      repository.recordUserDayActivity(
          actorRef,
          occurredAtAdjusted.atZone(ZoneOffset.UTC).toLocalDate(),
          occurredAtAdjusted,
          hasSession);
    }

    if (tripId == null) {
      return;
    }

    repository.ensureTripLifecycle(tripId);
    TripLifecycleRow current = repository.findTripLifecycle(tripId)
        .orElseThrow(() -> new IllegalStateException("trip_lifecycle row missing for " + tripId));

    long nextSeq = current.lastSeq();
    if (seq != null) {
      if (seq <= current.lastSeq()) {
        // Stale or out-of-order replay: never regress trip_lifecycle state fields.
        log.info("Skipping stale trip_lifecycle update tripId={} incomingSeq={} lastSeq={} eventType={}",
            tripId, seq, current.lastSeq(), eventType);
        return;
      }
      if (current.lastSeq() > 0 && seq > current.lastSeq() + 1) {
        long gaps = sequenceGaps.incrementAndGet();
        metrics.recordSequenceGap();
        log.warn("Sequence gap detected tripId={} expectedSeq={} incomingSeq={} totalGaps={}",
            tripId, current.lastSeq() + 1, seq, gaps);
      }
      nextSeq = seq;
    }

    TripLifecycleRow updated = applyTripEvent(current, nextSeq, eventType, occurredAtAdjusted, projectedData);
    repository.updateTripLifecycle(updated, Instant.now());
  }

  /** Returns the cumulative count of observed per-trip sequence gaps since startup. */
  public long sequenceGapCount() {
    return sequenceGaps.get();
  }

  private TripLifecycleRow applyTripEvent(
      TripLifecycleRow row,
      long nextSeq,
      String eventType,
      Instant at,
      JsonNode data) {
    Instant createdAt = row.createdAt();
    Instant datedAt = row.datedAt();
    Instant firstStopAt = row.firstStopAt();
    Instant firstInviteAt = row.firstInviteAt();
    Instant secondMemberAt = row.secondMemberAt();
    Instant startedAt = row.startedAt();
    Instant completedAt = row.completedAt();
    Instant deletedAt = row.deletedAt();
    int stopCount = row.stopCount();
    int aiStopCount = row.aiStopCount();
    int memberCount = row.memberCount();
    String collaborationMode = row.collaborationMode();
    String destinationCountry = row.destinationCountry();

    switch (eventType) {
      case "TripCreated" -> {
        createdAt = earliest(createdAt, at);
        if (data.path("hasDates").asBoolean(false)) {
          datedAt = earliest(datedAt, at);
        }
        collaborationMode = textOrDefault(data, "collaborationMode", collaborationMode);
        destinationCountry = textOrDefault(data, "destinationCountry", destinationCountry);
      }
      case "TripDatesChanged" -> datedAt = earliest(datedAt, at);
      case "TripDeleted" -> deletedAt = at;
      case "StopAdded" -> {
        firstStopAt = earliest(firstStopAt, at);
        stopCount += 1;
        if ("AI_DRAFT".equals(data.path("origin").asString(""))) {
          aiStopCount += 1;
        }
      }
      case "StopRemoved" -> stopCount = Math.max(0, stopCount - 1);
      case "MemberInvited" -> firstInviteAt = earliest(firstInviteAt, at);
      case "InvitationAccepted" -> {
        secondMemberAt = earliest(secondMemberAt, at);
        memberCount += 1;
      }
      case "MemberRemoved" -> memberCount = Math.max(1, memberCount - 1);
      case "TripStatusChanged" -> {
        String to = data.path("to").asString("");
        if ("ONGOING".equals(to)) {
          startedAt = earliest(startedAt, at);
        } else if ("COMPLETED".equals(to)) {
          completedAt = earliest(completedAt, at);
        }
      }
      case "CollaborationModeChanged" ->
          collaborationMode = textOrDefault(data, "mode", collaborationMode);
      default -> {
        // Other trip events (suggestions, expenses, days, moves) are retained in raw_server_events
        // and still advance last_seq cleanly.
      }
    }

    return new TripLifecycleRow(
        row.tripId(),
        nextSeq,
        createdAt,
        datedAt,
        firstStopAt,
        firstInviteAt,
        secondMemberAt,
        startedAt,
        completedAt,
        deletedAt,
        stopCount,
        aiStopCount,
        memberCount,
        collaborationMode,
        destinationCountry);
  }

  private static Instant earliest(Instant existing, Instant candidate) {
    if (existing == null || candidate.isBefore(existing)) {
      return candidate;
    }
    return existing;
  }

  private static String textOrDefault(JsonNode data, String field, String fallback) {
    JsonNode node = data.get(field);
    return (node != null && node.isString()) ? node.asString() : fallback;
  }
}
