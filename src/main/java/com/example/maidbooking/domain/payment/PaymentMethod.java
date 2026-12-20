package com.example.maidbooking.domain.payment;

public enum PaymentMethod {
    CARD,
    UPI,
    /** An external e-wallet (simulated), by wallet id. */
    WALLET,
    /** The customer's own balance in this service ("Money" in the apps). */
    BALANCE
}
