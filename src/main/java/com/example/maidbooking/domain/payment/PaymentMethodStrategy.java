package com.example.maidbooking.domain.payment;

import java.math.BigDecimal;

/** Checks one payment method's details and turns them into a gateway charge. */
public interface PaymentMethodStrategy {

    PaymentMethod method();

    ChargeRequest prepareCharge(PaymentDetails details, BigDecimal amount, IdempotencyKey key);
}
