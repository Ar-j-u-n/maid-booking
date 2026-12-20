package com.example.maidbooking.domain.booking;

/** Booking-level status, derived from its occurrences (never stored separately, so it can't drift). */
public enum BookingStatus {
    /** At least one live occurrence is still unpaid. */
    PENDING_PAYMENT,
    /** Every live occurrence is paid. */
    CONFIRMED,
    /** Nothing is live and at least one occurrence was cancelled. */
    CANCELLED,
    /** Every occurrence's hold ran out unpaid. */
    EXPIRED
}
