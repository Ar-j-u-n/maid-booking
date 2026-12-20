package com.example.maidbooking.domain.support;

import com.example.maidbooking.domain.payment.RefundDestination;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * How and when a report was settled.
 *
 * @param amount    what moved (0 for NONE)
 * @param refundTo  where a REFUND went; null for the other outcomes (credits always go to Money)
 * @param note      the support team's words to the customer; null when there are none
 * @param resolvedBy the admin's account id; null when it was settled automatically (an instant refund)
 */
public record Resolution(Outcome outcome, BigDecimal amount, RefundDestination refundTo, String note,
                         Instant resolvedAt, String resolvedBy) {

    public boolean automatic() {
        return resolvedBy == null;
    }
}
