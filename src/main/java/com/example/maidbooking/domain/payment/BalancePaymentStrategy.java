package com.example.maidbooking.domain.payment;

import java.math.BigDecimal;

/**
 * Pays from the customer's own balance. The account is never taken from the client: the payment service
 * puts the booking's customer in {@code accountId}.
 */
public final class BalancePaymentStrategy implements PaymentMethodStrategy {

    public static final String ACCOUNT = "accountId";

    @Override
    public PaymentMethod method() {
        return PaymentMethod.BALANCE;
    }

    @Override
    public ChargeRequest prepareCharge(PaymentDetails details, BigDecimal amount, IdempotencyKey key) {
        return new ChargeRequest(key, PaymentMethod.BALANCE, amount, "balance:" + details.require(ACCOUNT));
    }
}
