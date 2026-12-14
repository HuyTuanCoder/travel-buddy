package com.travelbuddy.expenseservice.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

/** Same error shape as itinerary-service: {error, message[, details]}. */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  private static ResponseEntity<Map<String, Object>> reply(HttpStatus status, String error, String message) {
    Map<String, Object> body = new HashMap<>();
    body.put("error", error);
    body.put("message", message);
    return new ResponseEntity<>(body, status);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
    Map<String, String> fieldErrors = new HashMap<>();
    ex.getBindingResult().getFieldErrors().forEach(e -> fieldErrors.put(e.getField(), e.getDefaultMessage()));
    ResponseEntity<Map<String, Object>> response =
        reply(HttpStatus.BAD_REQUEST, "Validation Failed", "One or more fields are invalid");
    response.getBody().put("details", fieldErrors);
    log.warn("[Validation Error] {}", fieldErrors);
    return response;
  }

  // An unknown category, a malformed date or a non-number amount
  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
    log.warn("[Unreadable body] {}", ex.getMessage());
    return reply(HttpStatus.BAD_REQUEST, "Bad Request", "The request body could not be read");
  }

  @ExceptionHandler(InvalidRequestException.class)
  public ResponseEntity<Map<String, Object>> handleInvalid(InvalidRequestException ex) {
    log.warn("[Invalid Request] {}", ex.getMessage());
    return reply(HttpStatus.BAD_REQUEST, "Bad Request", ex.getMessage());
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<Map<String, Object>> handleDenied(AccessDeniedException ex) {
    log.warn("[Access Denied] {}", ex.getMessage());
    return reply(HttpStatus.FORBIDDEN, "Forbidden", ex.getMessage());
  }

  @ExceptionHandler(NotFoundException.class)
  public ResponseEntity<Map<String, Object>> handleNotFound(NotFoundException ex) {
    log.warn("[Not Found] {}", ex.getMessage());
    return reply(HttpStatus.NOT_FOUND, "Not Found", ex.getMessage());
  }

  @ExceptionHandler(ServiceUnavailableException.class)
  public ResponseEntity<Map<String, Object>> handleUnavailable(ServiceUnavailableException ex) {
    log.warn("[Service Unavailable] {}", ex.getMessage());
    return reply(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", ex.getMessage());
  }
}
