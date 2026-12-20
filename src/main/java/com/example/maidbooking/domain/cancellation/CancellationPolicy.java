package com.example.maidbooking.domain.cancellation;

import com.example.maidbooking.domain.booking.BookingOccurrence;
import java.math.BigDecimal;
import java.time.Instant;

/** Decides how much of a paid occurrence is refunded when it is cancelled. */
public interface CancellationPolicy {

    RefundResult evaluate(BookingOccurrence occurrence, BigDecimal amountPaid, Instant cancelledAt);
}
