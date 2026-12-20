package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;

/** Client-chosen key that makes a payment request safe to retry. */
public record IdempotencyKey(String value) {

    private static final int MAX_LENGTH = 128;

    public IdempotencyKey {
        if (value == null || value.isBlank()) {
            throw new ValidationException("Idempotency-Key is required");
        }
        value = value.trim();
        if (value.length() > MAX_LENGTH) {
            throw new ValidationException("Idempotency-Key must be at most " + MAX_LENGTH + " characters");
        }
    }
}
