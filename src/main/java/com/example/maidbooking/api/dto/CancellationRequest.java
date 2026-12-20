package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.payment.RefundDestination;

/**
 * {@code scope} left out means the booking's one visit, or what's left of a series (as {@code cancel} in a booking
 * says). {@code occurrenceId} is for SINGLE_OCCURRENCE on a booking with several occurrences. {@code refundTo}: ORIGINAL
 * (default) or BALANCE, to have a card or UPI refund in the balance at once.
 */
public record CancellationRequest(CancellationScope scope, String occurrenceId, RefundDestination refundTo) {
}
