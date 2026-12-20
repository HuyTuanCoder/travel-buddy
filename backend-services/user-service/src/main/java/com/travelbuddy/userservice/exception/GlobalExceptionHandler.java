package com.travelbuddy.userservice.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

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

  // 400 — the body is not JSON, or a value cannot be read. The parser's message is logged, not
  // returned: it can quote internal class names.
  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException ex) {
    log.warn("[Unreadable Body] {}", ex.getMessage());
    return new ResponseEntity<>(
        Map.of("error", "Bad Request", "message", "Request body is missing or malformed"), HttpStatus.BAD_REQUEST);
  }

  // Spring's own request errors (missing header or parameter 400, wrong method 405, wrong content type 415,
  // unknown path 404) carry their status. Without this the catch-all below would turn them into 500s.
  @ExceptionHandler({
      ServletRequestBindingException.class,
      HttpRequestMethodNotSupportedException.class,
      HttpMediaTypeNotSupportedException.class,
      NoResourceFoundException.class})
  public ResponseEntity<Map<String, String>> handleSpringRequestError(Exception ex) {
    ErrorResponse error = (ErrorResponse) ex;
    HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
    String detail = String.valueOf(error.getBody().getDetail());
    log.warn("[Request Error] {} {}", status.value(), detail);
    return new ResponseEntity<>(Map.of("error", status.getReasonPhrase(), "message", detail), status);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> handleGeneric(Exception ex) {
    log.error("[Unhandled Exception] {}", ex.getMessage(), ex);
    return new ResponseEntity<>(
        Map.of("error", "Internal Server Error", "message", "An unexpected error occurred"),
        HttpStatus.INTERNAL_SERVER_ERROR);
  }
}
