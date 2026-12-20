package com.example.maidbooking.domain.shared;

/** Base type for broken business rules. It carries no HTTP or framework meaning; the API layer maps it. */
public abstract class DomainException extends RuntimeException {

    protected DomainException(String message) {
        super(message);
    }
}
