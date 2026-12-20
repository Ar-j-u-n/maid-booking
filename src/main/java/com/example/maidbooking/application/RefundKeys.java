package com.example.maidbooking.application;

import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentRecord;

/**
 * One refund key per payment, used by every refund path, so the gateway refunds a payment at most once
 * even if two paths race.
 */
final class RefundKeys {

    private RefundKeys() {
    }

    static IdempotencyKey forPayment(PaymentRecord payment) {
        return new IdempotencyKey("refund-" + payment.id());
    }
}
