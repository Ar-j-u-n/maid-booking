package com.example.maidbooking.application;

import com.example.maidbooking.domain.payment.PaymentRecord;

/** {@code replayed} is true when the Idempotency-Key was seen before and no new charge was made. */
public record PaymentOutcome(PaymentRecord payment, boolean replayed) {
}
