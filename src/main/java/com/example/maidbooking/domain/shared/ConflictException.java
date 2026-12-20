package com.example.maidbooking.domain.shared;

/**
 * The request is well formed but clashes with the current state (taken slot, wrong status, reused key...).
 * {@link #code()} is a stable, machine-readable reason that API clients can branch on.
 */
public class ConflictException extends DomainException {

    private final String code;

    public ConflictException(String message) {
        this(message, "CONFLICT");
    }

    public ConflictException(String message, String code) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
