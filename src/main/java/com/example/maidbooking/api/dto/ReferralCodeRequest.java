package com.example.maidbooking.api.dto;

import jakarta.validation.constraints.NotBlank;

public record ReferralCodeRequest(@NotBlank String code) {
}
