package com.example.maidbooking.domain.partner;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** The platform's share of what a customer pays; the professional gets the rest. */
public record Commission(int percent) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public Commission {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("Commission must be 0-100%, not " + percent);
        }
    }

    /**
     * With a tip: the tip is the professional's in full, never commissioned. Refunds give the tip back
     * first, so a refund up to the tip leaves the visit's own payout untouched.
     */
    public BigDecimal payout(BigDecimal amountPaid, BigDecimal refunded, BigDecimal tip) {
        BigDecimal tipPaid = tip == null ? BigDecimal.ZERO : tip.min(amountPaid).max(BigDecimal.ZERO);
        BigDecimal tipRefunded = tipPaid.min(refunded);
        BigDecimal tipKept = tipPaid.subtract(tipRefunded);
        return payout(amountPaid.subtract(tipPaid), refunded.subtract(tipRefunded)).add(tipKept)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** (paid − refunded) × (100 − percent) / 100, to 2 decimals (half up); never below 0. */
    public BigDecimal payout(BigDecimal amountPaid, BigDecimal refunded) {
        if (amountPaid == null || refunded == null) {
            throw new ValidationException("amountPaid and refunded are required");
        }
        BigDecimal kept = amountPaid.subtract(refunded).max(BigDecimal.ZERO);
        return kept.multiply(BigDecimal.valueOf(100L - percent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
