package com.travelbuddy.itineraryservice.directory;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Asks user-service who a person is. itinerary-service only stores user ids; this is the one place that
 * turns them into names and emails, so the rest of the service never calls user-service itself.
 */
public interface UserDirectory {

  /** One person as user-service knows them. */
  record Person(String id, String displayName, String email) {
  }

  /**
   * Finds the account that uses this email.
   *
   * @return the person, or empty when no account uses the email
   * @throws UserDirectoryUnavailableException when user-service cannot be reached or answers an error
   */
  Optional<Person> findByEmail(String email);

  /**
   * Resolves ids to people in one call. Never throws: a failed lookup returns an empty map so a trip page
   * still loads, showing ids instead of names.
   */
  Map<String, Person> peopleById(Collection<String> ids);
}
