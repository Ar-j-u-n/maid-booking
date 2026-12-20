package com.example.maidbooking.domain.cancellation;

import java.math.BigDecimal;

/** What a cancelled occurrence gets back, and which rule decided it. */
public record RefundResult(String occurrenceId, BigDecimal amountPaid, BigDecimal refundAmount, String rule) {

    public static RefundResult notPaid(String occurrenceId) {
        return new RefundResult(occurrenceId, BigDecimal.ZERO, BigDecimal.ZERO, "NOT_PAID");
    }
}
