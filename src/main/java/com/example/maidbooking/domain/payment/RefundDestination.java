package com.example.maidbooking.domain.payment;

/** Where a refund goes: back to the card or UPI account that paid, or to the customer's balance at once. */
public enum RefundDestination {
    ORIGINAL,
    BALANCE
}
