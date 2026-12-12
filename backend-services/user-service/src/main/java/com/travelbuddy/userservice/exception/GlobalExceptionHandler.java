package com.travelbuddy.userservice.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

/** Same error body shape as itinerary-service: { error, message, details? }. */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
    Map<String, String> fieldErrors = new HashMap<>();
    ex.getBindingResult().getFieldErrors().forEach(e -> fieldErrors.put(e.getField(), e.getDefaultMessage()));
    Map<String, Object> body = new HashMap<>();
    body.put("error", "Validation Failed");
    body.put("message", "One or more fields are invalid");
    body.put("details", fieldErrors);
    return new ResponseEntity<>(body, HttpStatus.BAD_REQUEST);
  }

  @ExceptionHandler(ProfileNotFoundException.class)
  public ResponseEntity<Map<String, String>> handleNotFound(ProfileNotFoundException ex) {
    return new ResponseEntity<>(Map.of("error", "Not Found", "message", ex.getMessage()), HttpStatus.NOT_FOUND);
  }

  @ExceptionHandler(InvalidRequestException.class)
  public ResponseEntity<Map<String, String>> handleInvalid(InvalidRequestException ex) {
    return new ResponseEntity<>(Map.of("error", "Bad Request", "message", ex.getMessage()), HttpStatus.BAD_REQUEST);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> handleGeneric(Exception ex) {
    log.error("[Unhandled Exception] {}", ex.getMessage(), ex);
    return new ResponseEntity<>(
        Map.of("error", "Internal Server Error", "message", "An unexpected error occurred"),
        HttpStatus.INTERNAL_SERVER_ERROR);
  }
}
