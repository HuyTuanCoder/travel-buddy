package com.travelbuddy.userservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * What the rest of the app knows about a person besides their login: a name to show instead of an id.
 * The id is the same UUID auth-service gives the credential, so no mapping table is needed.
 */
@Entity
@Table(name = "user_profile")
public class UserProfile {

  @Id
  private UUID id;

  // Stored lower-cased so a lookup by email never depends on how the person typed it
  @Column(nullable = false, unique = true, updatable = false)
  private String email;

  @Column(name = "display_name", nullable = false, length = 60)
  private String displayName;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @PrePersist
  protected void onCreate() {
    createdAt = Instant.now();
  }

  public UUID getId() { return id; }
  public void setId(UUID id) { this.id = id; }

  public String getEmail() { return email; }
  public void setEmail(String email) { this.email = email; }

  public String getDisplayName() { return displayName; }
  public void setDisplayName(String displayName) { this.displayName = displayName; }

  public Instant getCreatedAt() { return createdAt; }
}
