package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.wallet.Bucket;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** Positive adds, negative takes away; {@code note} (3–200 characters) says why and goes in the audit log. */
public record AdjustmentRequest(@NotNull Bucket bucket, @NotNull BigDecimal amount, String note) {
}
