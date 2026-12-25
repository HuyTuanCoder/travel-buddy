package com.travelbuddy.itineraryservice.repository;

import com.travelbuddy.itineraryservice.model.OutboxEvent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Persistence boundary for {@code itinerary.outbox}.
 */
@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

  /**
   * Claims a batch of unsent outbox rows ordered by creation time and ID.
   *
   * <p>The {@code SKIP_LOCKED} hint ({@code -2}) translates to {@code FOR UPDATE SKIP LOCKED} on
   * PostgreSQL so multiple relay replicas process disjoint batches instead of blocking each other
   * or double-sending rows concurrently.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
  @Query("SELECT e FROM OutboxEvent e WHERE e.sentAt IS NULL ORDER BY e.createdAt ASC, e.id ASC")
  List<OutboxEvent> claimUnsentBatch(Pageable pageable);

  /** Deletes sent outbox rows older than {@code cutoff} to bound table growth. */
  @Modifying
  @Query("DELETE FROM OutboxEvent e WHERE e.sentAt IS NOT NULL AND e.sentAt < :cutoff")
  int deleteSentBefore(@Param("cutoff") Instant cutoff);
}
