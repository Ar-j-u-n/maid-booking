package com.example.maidbooking.domain.cancellation;

import com.example.maidbooking.domain.booking.BookingOccurrence;
import java.math.BigDecimal;
import java.time.Instant;

/** Always refunds everything, e.g. for cancellations the platform or the maid causes. */
public final class FullRefundCancellationPolicy implements CancellationPolicy {

    @Override
    public RefundResult evaluate(BookingOccurrence occurrence, BigDecimal amountPaid, Instant cancelledAt) {
        if (amountPaid.signum() <= 0) {
            return RefundResult.notPaid(occurrence.id());
        }
        return new RefundResult(occurrence.id(), amountPaid, amountPaid, "FULL_REFUND");
    }
}
