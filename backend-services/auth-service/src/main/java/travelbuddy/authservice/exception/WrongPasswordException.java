package travelbuddy.authservice.exception;

/** The "current password" given when changing a password is not the account's password. */
public class WrongPasswordException extends RuntimeException {

  public WrongPasswordException() {
    super("Current password is incorrect.");
  }
}
