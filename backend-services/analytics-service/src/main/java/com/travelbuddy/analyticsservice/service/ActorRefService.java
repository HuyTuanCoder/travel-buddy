package com.travelbuddy.analyticsservice.service;

import com.travelbuddy.analyticsservice.repository.AnalyticsRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Resolves real user IDs to pseudonymous analytics {@code actor_ref} IDs backed by {@code actor_map}
 * ({@code AN7}). Every raw and fact table references only {@code actor_ref}.
 */
@Service
public class ActorRefService {

  private final AnalyticsRepository repository;

  public ActorRefService(AnalyticsRepository repository) {
    this.repository = repository;
  }

  /**
   * Returns a stable pseudonymous {@code actor_ref} for {@code userId}, or {@code null} when
   * {@code userId} is {@code null}.
   */
  public UUID resolve(UUID userId) {
    if (userId == null) {
      return null;
    }
    return repository.findOrCreateActorRef(userId);
  }
}
