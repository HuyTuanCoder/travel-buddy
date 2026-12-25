package com.travelbuddy.itineraryservice.repository;

import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ItineraryRepository extends JpaRepository<Itinerary, UUID> {

  // Trips of these statuses whose first day is on or before the given date (trips without dates never match)
  List<Itinerary> findByStatusInAndStartDateLessThanEqual(Collection<ItineraryStatus> statuses, LocalDate startDate);

  /**
   * Acquires a row-level write lock ({@code SELECT ... FOR UPDATE}) on the trip so concurrent
   * transactions assign distinct, consecutive {@code event_seq} numbers to outbox events.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT i FROM Itinerary i WHERE i.id = :id")
  Optional<Itinerary> findByIdForUpdate(@Param("id") UUID id);
}
