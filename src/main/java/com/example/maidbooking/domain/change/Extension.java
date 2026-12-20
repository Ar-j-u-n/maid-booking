package com.example.maidbooking.domain.change;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * More time asked for while a visit is under way. The customer pays when asking; the professional then accepts
 * (the visit's end moves and the extra is part of their payout) or declines (the payment is refunded in full).
 * Not answered within the rules' time, or the visit finished first: it lapses and is refunded too.
 * <pre>
 *   PENDING --accept--> ACCEPTED
 *   PENDING --decline-> DECLINED   (refunded)
 *   PENDING --lapse---> LAPSED     (refunded)
 * </pre>
 *
 * @param paymentId the extra payment, recorded against the visit like its first one
 */
public record Extension(String id, String bookingId, String occurrenceId, String maidId, int minutes,
                        BigDecimal amount, String paymentId, Status status, Instant requestedAt,
                        Instant answeredAt) {

    public enum Status { PENDING, ACCEPTED, DECLINED, LAPSED }

    public Extension {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(requestedAt, "requestedAt");
        if (minutes <= 0) {
            throw new IllegalArgumentException("An extension adds some minutes");
        }
    }

    public boolean isPending() {
        return status == Status.PENDING;
    }

    /** Answers a pending request; answering it the same way again changes nothing, another way is refused. */
    public Extension answer(Status answer, Instant now) {
        if (status == answer) {
            return this;
        }
        if (status != Status.PENDING) {
            throw new InvalidStateTransitionException("This request for more time was already "
                    + status.name().toLowerCase(java.util.Locale.ROOT), "EXTENSION_ANSWERED");
        }
        return new Extension(id, bookingId, occurrenceId, maidId, minutes, amount, paymentId, answer, requestedAt, now);
    }
}
