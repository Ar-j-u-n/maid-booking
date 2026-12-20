package com.example.maidbooking.domain.account;

public enum AccountStatus {
    ACTIVE,
    /** Signed out everywhere and can't sign in; an admin can lift it. */
    SUSPENDED,
    /** Personal data removed; the id stays so bookings and money records still add up. */
    DELETED
}
