package com.travelbuddy.userservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchLookupRequest(
    @NotNull(message = "ids is required")
    @Size(max = 100, message = "At most 100 ids per request")
    List<String> ids) {
}
