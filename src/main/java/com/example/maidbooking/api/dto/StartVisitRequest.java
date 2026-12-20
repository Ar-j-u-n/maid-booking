package com.example.maidbooking.api.dto;

import jakarta.validation.constraints.NotBlank;

/** The 4-digit code the customer reads out at the door. */
public record StartVisitRequest(@NotBlank String code) {
}
