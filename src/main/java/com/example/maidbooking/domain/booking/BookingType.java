package com.example.maidbooking.domain.booking;

public enum BookingType {
    /** Starts now, for a number of minutes. */
    INSTANT,
    /** One future window. */
    SCHEDULED,
    /** A window that repeats; materialized into concrete occurrences over a bounded horizon. */
    RECURRING
}
