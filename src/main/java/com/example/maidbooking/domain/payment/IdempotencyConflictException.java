package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ConflictException;

/** The key was already used for a different request, or the first request with it is still running. */
public class IdempotencyConflictException extends ConflictException {

    private IdempotencyConflictException(String message, String code) {
        super(message, code);
    }

    /** IDEMPOTENCY_CONFLICT: the key was used for a different request. Use a new key. */
    public static IdempotencyConflictException differentRequest(String message) {
        return new IdempotencyConflictException(message, "IDEMPOTENCY_CONFLICT");
    }

    /** IDEMPOTENCY_IN_PROGRESS: the first request with this key hasn't finished. Ask again shortly, same key. */
    public static IdempotencyConflictException inProgress(String message) {
        return new IdempotencyConflictException(message, "IDEMPOTENCY_IN_PROGRESS");
    }
}
