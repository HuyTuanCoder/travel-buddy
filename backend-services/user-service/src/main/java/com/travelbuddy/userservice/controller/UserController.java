package com.travelbuddy.userservice.controller;

import com.travelbuddy.userservice.dto.BatchLookupRequest;
import com.travelbuddy.userservice.dto.ProfileResponse;
import com.travelbuddy.userservice.dto.UpdateProfileRequest;
import com.travelbuddy.userservice.service.UserProfileService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/users")
public class UserController {

  private final UserProfileService service;

  public UserController(UserProfileService service) {
    this.service = service;
  }

  // GET /users/me: the signed-in person's profile, created on first use
  @GetMapping("/me")
  public ProfileResponse me(
      @RequestHeader("X-User-Id") String userId,
      @RequestHeader(value = "X-User-Email", defaultValue = "") String email) {
    return service.getOrCreateMe(userId, email);
  }

  // PUT /users/me: change the display name
  @PutMapping("/me")
  public ProfileResponse updateMe(
      @RequestHeader("X-User-Id") String userId,
      @Valid @RequestBody UpdateProfileRequest request) {
    return service.updateDisplayName(userId, request.displayName());
  }

  // GET /users/lookup?email=: one profile by exact email, 404 when nobody uses it
  @GetMapping("/lookup")
  public ProfileResponse lookup(@RequestParam("email") String email) {
    return service.lookupByEmail(email);
  }

  // POST /users/batch: names for a list of ids, used by other services to replace ids with people
  @PostMapping("/batch")
  public List<ProfileResponse> batch(@Valid @RequestBody BatchLookupRequest request) {
    return service.batch(request.ids());
  }
}
