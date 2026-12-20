package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.payment.PaymentMethod;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * {@code occurrenceId} can be left out for a booking with one occurrence.
 * details: CARD {cardToken}, UPI {vpa}, WALLET {walletId}.
 */
public record PaymentRequest(String occurrenceId, @NotNull PaymentMethod method, Map<String, String> details) {
}
