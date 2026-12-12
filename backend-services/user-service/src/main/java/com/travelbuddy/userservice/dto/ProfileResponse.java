package com.travelbuddy.userservice.dto;

import java.util.UUID;

/** One person as other services and the browser see them. */
public record ProfileResponse(UUID id, String displayName, String email) {
}
