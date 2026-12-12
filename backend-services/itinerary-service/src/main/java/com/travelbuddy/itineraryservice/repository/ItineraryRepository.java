package com.travelbuddy.itineraryservice.repository;

import com.travelbuddy.itineraryservice.model.Itinerary;
import com.travelbuddy.itineraryservice.model.ItineraryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface ItineraryRepository extends JpaRepository<Itinerary, UUID> {

  // Trips of these statuses whose first day is on or before the given date (trips without dates never match)
  List<Itinerary> findByStatusInAndStartDateLessThanEqual(Collection<ItineraryStatus> statuses, LocalDate startDate);
}
