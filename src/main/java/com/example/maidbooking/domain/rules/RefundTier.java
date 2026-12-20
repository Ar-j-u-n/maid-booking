package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;

/** Cancelling at least {@code hoursBefore} hours before the visit refunds {@code refundPercent}% of it. */
public record RefundTier(int hoursBefore, int refundPercent) {

    public RefundTier {
        if (hoursBefore < 0 || hoursBefore > 24 * 14) {
            throw new ValidationException("A refund tier's notice must be 0 to 336 hours");
        }
        if (refundPercent < 0 || refundPercent > 100) {
            throw new ValidationException("A refund must be 0 to 100%");
        }
    }
}
