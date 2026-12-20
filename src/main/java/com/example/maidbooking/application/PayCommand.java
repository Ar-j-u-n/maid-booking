package com.example.maidbooking.application;

import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import java.util.Map;

/** Pay one occurrence of a booking. {@code occurrenceId} may be null when the booking has only one. */
public record PayCommand(
        String bookingId,
        String occurrenceId,
        PaymentMethod method,
        Map<String, String> details,
        IdempotencyKey idempotencyKey) {
}
