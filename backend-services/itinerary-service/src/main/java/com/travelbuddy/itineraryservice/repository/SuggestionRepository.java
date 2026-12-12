package com.travelbuddy.itineraryservice.repository;

import com.travelbuddy.itineraryservice.model.Suggestion;
import com.travelbuddy.itineraryservice.model.SuggestionKind;
import com.travelbuddy.itineraryservice.model.SuggestionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SuggestionRepository extends JpaRepository<Suggestion, UUID> {

  // Everything on a trip; the service filters what each caller may see
  List<Suggestion> findByItineraryIdOrderByCreatedAtAsc(UUID itineraryId);

  // The author's own suggestions in the given states (used by Send and Discard all)
  List<Suggestion> findByItineraryIdAndAuthorIdAndStatusIn(
      UUID itineraryId, String authorId, Collection<SuggestionStatus> statuses);

  // One person has at most one live suggestion per target: look it up so a second change updates it
  Optional<Suggestion> findFirstByItineraryIdAndAuthorIdAndKindAndTargetIdAndStatusIn(
      UUID itineraryId, String authorId, SuggestionKind kind, UUID targetId, Collection<SuggestionStatus> statuses);

  /**
   * Loads a suggestion holding a write lock until the transaction ends. Used by accept and reject so two
   * reviewers acting on the same suggestion are serialized: the second one then sees it already resolved.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM Suggestion s WHERE s.id = :id")
  Optional<Suggestion> findByIdForUpdate(@Param("id") UUID id);

  // Cascade delete: remove all suggestions when a trip is deleted
  @Modifying
  @Query("DELETE FROM Suggestion s WHERE s.itineraryId = :itineraryId")
  void deleteByItineraryId(@Param("itineraryId") UUID itineraryId);
}
