package com.example.maidbooking.application;

import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.cancellation.CancellationScope;

/** {@code refundTo} null means ORIGINAL: back to the card or UPI account that paid. */
public record CancelCommand(String bookingId, CancellationScope scope, String occurrenceId, RefundDestination refundTo) {

    public CancelCommand {
        refundTo = refundTo == null ? RefundDestination.ORIGINAL : refundTo;
    }

    public CancelCommand(String bookingId, CancellationScope scope, String occurrenceId) {
        this(bookingId, scope, occurrenceId, RefundDestination.ORIGINAL);
    }
}
