package com.example.maidbooking.domain.support;

import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A customer's report about one visit: a complaint, a damage claim or a refund for a visit that didn't happen as
 * booked. Kept apart from the booking; immutable.
 *
 * @param claimAmount what a DAMAGE claim asks for; null otherwise
 * @param refundTo    where the customer wants a refund to go (the card or UPI that paid, or Money)
 * @param requestKey  the Idempotency-Key it was sent with, so a repeat gets the same report back; may be null
 * @param resolution  null while OPEN
 */
public record SupportCase(String id, String bookingId, String occurrenceId, String customerId, String maidId,
                          SupportKind kind, String description, BigDecimal claimAmount, RefundDestination refundTo,
                          CaseStatus status, Instant openedAt, String requestKey, Resolution resolution) {

    public SupportCase {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(openedAt, "openedAt");
        refundTo = refundTo == null ? RefundDestination.ORIGINAL : refundTo;
        description = description == null ? "" : description;
    }

    public static SupportCase open(String bookingId, String occurrenceId, String customerId, String maidId,
                                   SupportKind kind, String description, BigDecimal claimAmount,
                                   RefundDestination refundTo, Instant now, String requestKey) {
        return new SupportCase(UUID.randomUUID().toString(), bookingId, occurrenceId, customerId, maidId, kind,
                description, claimAmount, refundTo, CaseStatus.OPEN, now, requestKey, null);
    }

    public boolean isOpen() {
        return status == CaseStatus.OPEN;
    }

    /** Settled: money moved or a repeat visit was given. Refused unless OPEN (CASE_CLOSED). */
    public SupportCase resolve(Resolution resolution) {
        requireOpen();
        CaseStatus next = resolution.outcome() == Outcome.NONE ? CaseStatus.REJECTED : CaseStatus.RESOLVED;
        return new SupportCase(id, bookingId, occurrenceId, customerId, maidId, kind, description, claimAmount,
                refundTo, next, openedAt, requestKey, resolution);
    }

    private void requireOpen() {
        if (!isOpen()) {
            throw new InvalidStateTransitionException("This report was settled already", "CASE_CLOSED");
        }
    }
}
