package com.travelbuddy.itineraryservice.exception;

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
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  // Catches @Valid failures (e.g., @NotBlank, @Size) and returns field-level errors
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, Object>> handleValidationErrors(MethodArgumentNotValidException ex) {
    Map<String, String> fieldErrors = new HashMap<>();
    ex.getBindingResult().getFieldErrors().forEach(error ->
        fieldErrors.put(error.getField(), error.getDefaultMessage())
    );

    Map<String, Object> errorResponse = new HashMap<>();
    errorResponse.put("error", "Validation Failed");
    errorResponse.put("message", "One or more fields are invalid");
    errorResponse.put("details", fieldErrors);

    log.warn("[Validation Error] {}", fieldErrors);
    return new ResponseEntity<>(errorResponse, HttpStatus.BAD_REQUEST);
  }

  // 404 — itinerary not found
  @ExceptionHandler(ItineraryNotFoundException.class)
  public ResponseEntity<Map<String, String>> handleNotFound(ItineraryNotFoundException ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Not Found");
    errorResponse.put("message", ex.getMessage());

    log.warn("[Not Found] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.NOT_FOUND);
  }

  // 403 — insufficient permissions
  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<Map<String, String>> handleAccessDenied(AccessDeniedException ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Forbidden");
    errorResponse.put("message", ex.getMessage());

    log.warn("[Access Denied] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.FORBIDDEN);
  }

  // 400 — business logic validation (e.g., can't invite yourself, invalid action)
  @ExceptionHandler(InvalidRequestException.class)
  public ResponseEntity<Map<String, String>> handleInvalidRequest(InvalidRequestException ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Bad Request");
    errorResponse.put("message", ex.getMessage());

    log.warn("[Invalid Request] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.BAD_REQUEST);
  }

  // 409 — duplicate resource (e.g., user already invited, already a member)
  @ExceptionHandler(ConflictException.class)
  public ResponseEntity<Map<String, String>> handleConflict(ConflictException ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Conflict");
    errorResponse.put("message", ex.getMessage());

    log.warn("[Conflict] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.CONFLICT);
  }

  // 409 — shortening a trip would remove days that have stops; the body lists them so the UI can ask
  @ExceptionHandler(DaysHaveStopsException.class)
  public ResponseEntity<Map<String, Object>> handleDaysHaveStops(DaysHaveStopsException ex) {
    Map<String, Object> errorResponse = new HashMap<>();
    errorResponse.put("error", "Conflict");
    errorResponse.put("message", ex.getMessage());
    errorResponse.put("daysWithStops", ex.getDayNumbers());

    log.warn("[Conflict] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.CONFLICT);
  }

  // 503 — a service we depend on (user-service) is not answering
  @ExceptionHandler(ServiceUnavailableException.class)
  public ResponseEntity<Map<String, String>> handleUnavailable(ServiceUnavailableException ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Service Unavailable");
    errorResponse.put("message", ex.getMessage());

    log.warn("[Service Unavailable] {}", ex.getMessage());
    return new ResponseEntity<>(errorResponse, HttpStatus.SERVICE_UNAVAILABLE);
  }

  // 400 — the body is not JSON, or a value cannot be read (e.g. an unknown enum name). The parser's
  // message is logged, not returned: it can quote internal class names.
  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException ex) {
    log.warn("[Unreadable Body] {}", ex.getMessage());
    return badRequest("Request body is missing or malformed");
  }

  // 400 — a path or query value has the wrong type (e.g. an id that is not a UUID)
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Map<String, String>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
    log.warn("[Type Mismatch] {}={}", ex.getName(), ex.getValue());
    return badRequest("Invalid value for '" + ex.getName() + "'");
  }

  // Spring's own request errors (missing header 400, wrong method 405, wrong content type 415, unknown
  // path 404) carry their status. Without this the catch-all below would turn them into 500s.
  @ExceptionHandler({
      ServletRequestBindingException.class,
      HttpRequestMethodNotSupportedException.class,
      HttpMediaTypeNotSupportedException.class,
      NoResourceFoundException.class})
  public ResponseEntity<Map<String, String>> handleSpringRequestError(Exception ex) {
    ErrorResponse error = (ErrorResponse) ex;
    HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", status.getReasonPhrase());
    errorResponse.put("message", error.getBody().getDetail());

    log.warn("[Request Error] {} {}", status.value(), error.getBody().getDetail());
    return new ResponseEntity<>(errorResponse, status);
  }

  private static ResponseEntity<Map<String, String>> badRequest(String message) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Bad Request");
    errorResponse.put("message", message);
    return new ResponseEntity<>(errorResponse, HttpStatus.BAD_REQUEST);
  }

  // Catch-all for any unhandled exceptions — prevents stack traces from leaking to the client
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> handleGeneric(Exception ex) {
    Map<String, String> errorResponse = new HashMap<>();
    errorResponse.put("error", "Internal Server Error");
    errorResponse.put("message", "An unexpected error occurred");

    log.error("[Unhandled Exception] {}", ex.getMessage(), ex);
    return new ResponseEntity<>(errorResponse, HttpStatus.INTERNAL_SERVER_ERROR);
  }
}
