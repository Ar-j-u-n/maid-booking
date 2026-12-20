package com.example.maidbooking.api.dto;

/**
 * Whether the customer can cancel the booking now. Worked out by the same rule the cancel call enforces, so an
 * app never shows a Cancel button the server would refuse. {@code reason} is the code that call would give
 * (ALREADY_CANCELLED, ALREADY_STARTED, ALREADY_ENDED, HOLD_EXPIRED, NOTHING_TO_CANCEL) when it can't.
 */
public record CancelState(boolean allowed, String reason) {

    public static final CancelState ALLOWED = new CancelState(true, null);

    public static CancelState refused(String reason) {
        return new CancelState(false, reason);
    }
}
