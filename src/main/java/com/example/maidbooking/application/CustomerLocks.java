package com.example.maidbooking.application;

/**
 * Lock keys for a customer's checkout. Booking with a coupon or the Pass, and buying a Pass, check what the customer
 * has used and then write; under this one lock per customer, two checkouts at once can't both pass the check
 * (a one-use coupon used twice, the last Pass visit spent twice, two Passes bought under different keys).
 * With PostgreSQL the lock holds across servers ({@code MaidLockManager}).
 */
public final class CustomerLocks {

    private CustomerLocks() {
    }

    public static String checkout(String customerId) {
        return "checkout:" + customerId;
    }
}
