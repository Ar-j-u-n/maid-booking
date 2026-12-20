package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One payment attempt for one booking occurrence. Kept apart from the booking so a recurring booking
 * is paid visit by visit. Immutable.
 */
public record PaymentRecord(
        String id,
        String bookingId,
        String occurrenceId,
        PaymentMethod method,
        BigDecimal amount,
        PaymentStatus status,
        String gatewayReference,
        String failureReason,
        BigDecimal refundedAmount,
        IdempotencyKey idempotencyKey,
        Instant createdAt,
        Instant refundedAt,
        /** Where the refund went; null until refunded. A payment from the balance is always refunded to it. */
        RefundDestination refundedTo) {

    public PaymentRecord(String id, String bookingId, String occurrenceId, PaymentMethod method, BigDecimal amount,
                         PaymentStatus status, String gatewayReference, String failureReason,
                         BigDecimal refundedAmount, IdempotencyKey idempotencyKey, Instant createdAt,
                         Instant refundedAt) {
        this(id, bookingId, occurrenceId, method, amount, status, gatewayReference, failureReason, refundedAmount,
                idempotencyKey, createdAt, refundedAt, null);
    }

    public static PaymentRecord succeeded(String bookingId, String occurrenceId, PaymentMethod method, BigDecimal amount,
                                          String gatewayReference, IdempotencyKey key, Instant now) {
        return new PaymentRecord(UUID.randomUUID().toString(), bookingId, occurrenceId, method, amount,
                PaymentStatus.SUCCEEDED, gatewayReference, null, BigDecimal.ZERO, key, now, null);
    }

    public static PaymentRecord failed(String bookingId, String occurrenceId, PaymentMethod method, BigDecimal amount,
                                       String reason, IdempotencyKey key, Instant now) {
        return new PaymentRecord(UUID.randomUUID().toString(), bookingId, occurrenceId, method, amount,
                PaymentStatus.FAILED, null, reason, BigDecimal.ZERO, key, now, null);
    }

    /** Refunds once, fully or partly. A second refund, or refunding a failed payment, is refused. */
    public PaymentRecord refund(BigDecimal refundAmount, Instant now) {
        return refund(refundAmount, now, RefundDestination.ORIGINAL);
    }

    public PaymentRecord refund(BigDecimal refundAmount, Instant now, RefundDestination destination) {
        if (status != PaymentStatus.SUCCEEDED) {
            throw new InvalidStateTransitionException("Payment " + id + " is " + status + " and cannot be refunded");
        }
        if (refundAmount == null || refundAmount.signum() <= 0 || refundAmount.compareTo(amount) > 0) {
            throw new ValidationException("Refund must be more than 0 and at most " + amount);
        }
        RefundDestination to = method == PaymentMethod.BALANCE ? RefundDestination.BALANCE : destination;
        return new PaymentRecord(id, bookingId, occurrenceId, method, amount, PaymentStatus.REFUNDED,
                gatewayReference, failureReason, refundAmount, idempotencyKey, createdAt, now, to);
    }
}
