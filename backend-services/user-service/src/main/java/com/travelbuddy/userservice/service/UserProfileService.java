package com.travelbuddy.userservice.service;

import com.travelbuddy.userservice.dto.ProfileResponse;
import com.travelbuddy.userservice.exception.InvalidRequestException;
import com.travelbuddy.userservice.exception.ProfileNotFoundException;
import com.travelbuddy.userservice.model.UserProfile;
import com.travelbuddy.userservice.repository.UserProfileRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class UserProfileService {

  private final UserProfileRepository repository;

  public UserProfileService(UserProfileRepository repository) {
    this.repository = repository;
  }

  /**
   * The signed-in person's profile, created on the first call. Not transactional on purpose: each
   * repository call is its own transaction, so a lost insert race can be caught and re-read instead
   * of leaving a rolled-back transaction behind.
   *
   * @param userId the credential id from the gateway's X-User-Id header
   * @param email  the address from the gateway's X-User-Email header; blank means the token had none
   */
  public ProfileResponse getOrCreateMe(String userId, String email) {
    UUID id = parseId(userId);
    return repository.findById(id)
        .map(UserProfileService::toResponse)
        .orElseGet(() -> create(id, email));
  }

  public ProfileResponse updateDisplayName(String userId, String displayName) {
    UserProfile profile = repository.findById(parseId(userId))
        .orElseThrow(() -> new ProfileNotFoundException("Profile not found"));
    profile.setDisplayName(displayName.trim());
    return toResponse(repository.save(profile));
  }

  public ProfileResponse lookupByEmail(String email) {
    return repository.findByEmail(normalize(email))
        .map(UserProfileService::toResponse)
        .orElseThrow(() -> new ProfileNotFoundException("No Travel Buddy account uses that email"));
  }

  /** Resolves ids to profiles in one query. Ids that are not valid or have no profile are skipped. */
  public List<ProfileResponse> batch(List<String> ids) {
    Set<UUID> wanted = new LinkedHashSet<>();
    for (String raw : ids) {
      try {
        wanted.add(UUID.fromString(raw));
      } catch (IllegalArgumentException | NullPointerException ignored) {
        // not an id we could ever have issued: skip it
      }
    }
    List<ProfileResponse> found = new ArrayList<>();
    repository.findAllById(wanted).forEach(p -> found.add(toResponse(p)));
    return found;
  }

  private ProfileResponse create(UUID id, String email) {
    if (email == null || email.isBlank()) {
      throw new InvalidRequestException("Your session has no email, so a profile cannot be created. Sign in again.");
    }
    UserProfile profile = new UserProfile();
    profile.setId(id);
    profile.setEmail(normalize(email));
    profile.setDisplayName(defaultName(email));
    try {
      return toResponse(repository.saveAndFlush(profile));
    } catch (DataIntegrityViolationException e) {
      // Two first requests for the same person raced and the other insert won: use its row
      return repository.findById(id).map(UserProfileService::toResponse).orElseThrow(() -> e);
    }
  }

  private static String defaultName(String email) {
    String local = email.trim().split("@", 2)[0];
    String name = local.isBlank() ? email.trim() : local;
    return name.length() > 60 ? name.substring(0, 60) : name;
  }

  private static String normalize(String email) {
    return email.trim().toLowerCase(Locale.ROOT);
  }

  private static UUID parseId(String userId) {
    try {
      return UUID.fromString(userId);
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new InvalidRequestException("Invalid user id");
    }
  }

  private static ProfileResponse toResponse(UserProfile p) {
    return new ProfileResponse(p.getId(), p.getDisplayName(), p.getEmail());
  }
}
