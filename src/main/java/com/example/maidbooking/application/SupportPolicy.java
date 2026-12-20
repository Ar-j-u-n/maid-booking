package com.example.maidbooking.application;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;

/**
 * The rules for reports about visits.
 *
 * @param reportHours          a problem can be reported until this long after the visit ends
 * @param damageCover          the most damage claims pay out for one booking, in rupees
 * @param instantRefunds       how many instant refunds a customer gets in {@code instantRefundDays} before the next
 *                             one waits for the support team
 * @param instantRefundDays    the window for {@code instantRefunds}
 * @param refundDays           a refund to a card or UPI account arrives within this many days (shown to the customer)
 * @param maxCredits           the most Money credits the support team can give for one report, in rupees
 */
public record SupportPolicy(int reportHours, BigDecimal damageCover, int instantRefunds, int instantRefundDays,
                            int refundDays, BigDecimal maxCredits) {

    public SupportPolicy {
        if (reportHours < 1 || reportHours > 24 * 30) {
            throw new ValidationException("Reports must be open for 1 hour to 30 days after a visit");
        }
        if (damageCover == null || damageCover.signum() < 0) {
            throw new ValidationException("The damage cover can't be negative");
        }
        if (instantRefunds < 0 || instantRefundDays < 1 || refundDays < 1) {
            throw new ValidationException("Instant refunds need a count of 0 or more and a window of a day or more");
        }
        if (maxCredits == null || maxCredits.signum() <= 0) {
            throw new ValidationException("The most credits must be more than 0");
        }
    }

    /** 24 hours to report, ₹6,000 damage cover, 2 instant refunds in 90 days, refunds within 7 days, ₹10,000 credits. */
    public static SupportPolicy standard() {
        return new SupportPolicy(24, BigDecimal.valueOf(6000), 2, 90, 7, BigDecimal.valueOf(10000));
    }
}
