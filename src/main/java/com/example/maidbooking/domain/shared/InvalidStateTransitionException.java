package com.example.maidbooking.domain.shared;

/** An entity was asked to move to a status its current status does not allow. */
public class InvalidStateTransitionException extends ConflictException {

    public InvalidStateTransitionException(String message) {
        this(message, "INVALID_STATE");
    }

    public InvalidStateTransitionException(String message, String code) {
        super(message, code);
    }
}
