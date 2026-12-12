package com.travelbuddy.itineraryservice.directory;

/** user-service could not be reached or failed; the caller should tell the person to try again. */
public class UserDirectoryUnavailableException extends RuntimeException {
  public UserDirectoryUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
