package travelbuddy.authservice.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import travelbuddy.authservice.dto.AuthResponse;
import travelbuddy.authservice.dto.ChangePasswordRequest;
import travelbuddy.authservice.dto.LoginRequest;
import travelbuddy.authservice.dto.RegisterRequest;
import travelbuddy.authservice.service.AuthService;

import java.util.UUID;

@RestController
@RequestMapping("/auth")
public class AuthController {

  private final AuthService authService;

  public AuthController(AuthService authService) {
    this.authService = authService;
  }

  @PostMapping("/register")
  public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
    // We return a 201 Created status for new resources
    return new ResponseEntity<>(authService.register(request), HttpStatus.CREATED);
  }

  @PostMapping("/login")
  public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
    // We return a standard 200 OK for successful logins
    return ResponseEntity.ok(authService.login(request));
  }

  /**
   * Change the signed-in user's password. The gateway has checked the token and names the user in
   * X-User-Id; this service is not reachable except through the gateway.
   */
  @PutMapping("/password")
  public ResponseEntity<Void> changePassword(@RequestHeader("X-User-Id") String userId,
                                             @Valid @RequestBody ChangePasswordRequest request) {
    authService.changePassword(UUID.fromString(userId), request);
    return ResponseEntity.noContent().build();
  }
}
