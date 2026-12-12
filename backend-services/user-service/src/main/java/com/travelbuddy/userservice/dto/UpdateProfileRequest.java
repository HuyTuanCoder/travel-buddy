package com.travelbuddy.userservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
    @NotBlank(message = "Display name is required")
    @Size(max = 60, message = "Display name must be 60 characters or less")
    String displayName) {
}
