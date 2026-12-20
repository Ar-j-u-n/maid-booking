package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.maid.Skill;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** One visit to price. {@code durationMinutes} defaults to an hour; {@code tip} (whole rupees) to none. */
public record QuoteRequest(@NotBlank String maidId, @NotNull Skill service, @NotNull OffsetDateTime start,
                           Integer durationMinutes, BigDecimal tip) {
}
