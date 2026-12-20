package com.example.maidbooking.domain.payment;

/**
 * <pre>
 *   SUCCEEDED --refund--> REFUNDED   (once; REFUNDED is final)
 *   FAILED                           (final; retry with a new Idempotency-Key)
 * </pre>
 */
public enum PaymentStatus {
    SUCCEEDED,
    FAILED,
    REFUNDED
}
