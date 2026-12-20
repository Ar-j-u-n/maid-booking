package com.example.maidbooking.api.dto;

import java.time.Instant;

public record AvailabilityResponse(String maidId, Instant start, Instant end, boolean available) {
}
