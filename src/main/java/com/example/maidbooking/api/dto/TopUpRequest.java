package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.payment.PaymentMethod;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.Map;

/** Whole rupees, paid with UPI {vpa} or CARD {cardToken} (simulated instruments only). */
public record TopUpRequest(@NotNull BigDecimal amount, @NotNull PaymentMethod method, Map<String, String> details) {
}
