package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import java.math.BigDecimal;

/**
 * One visit as the professional sees it: a paid occurrence, or a cancelled one that had been paid.
 *
 * @param amountPaid what the customer paid for this visit (0 if nothing)
 * @param refunded   what was given back
 * @param payout     the professional's share of what was kept, after commission; a coupon or Pass discount
 *                   counts as paid (the platform pays it)
 */
public record Job(Booking booking, BookingOccurrence occurrence, BigDecimal amountPaid, BigDecimal refunded,
                  BigDecimal payout) {

    /** What the visit brought in: paid, less refunds, plus any discount the platform covers. */
    public BigDecimal kept() {
        return amountPaid.subtract(refunded).add(occurrence.coveredByPlatform());
    }
}
