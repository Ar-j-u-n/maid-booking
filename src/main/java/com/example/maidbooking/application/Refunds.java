package com.example.maidbooking.application;

import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.cancellation.CancellationPolicy;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.payment.PaymentRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;

/**
 * Refunds the payment of one cancelled occurrence, sized by a CancellationPolicy. Shared by customer
 * cancellations and the professional's decline. A payment is refunded at most once: only a SUCCEEDED
 * payment is picked up, and the gateway call uses the payment's single refund key.
 */
final class Refunds {

    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    /** For refunds to the balance; null where they aren't offered. */
    private final WalletLedger ledger;

    Refunds(PaymentRepository payments, PaymentGateway gateway) {
        this(payments, gateway, null);
    }

    Refunds(PaymentRepository payments, PaymentGateway gateway, WalletLedger ledger) {
        this.payments = payments;
        this.gateway = gateway;
        this.ledger = ledger;
    }

    /**
     * @param occurrence the occurrence as it was before it was cancelled. Only one that was CONFIRMED has a
     *                   payment to refund here; a payment that succeeded but had not confirmed its occurrence
     *                   yet is refunded by PaymentService itself.
     */
    /** What {@link #refund} would give back now, without touching the payment. */
    RefundResult preview(BookingOccurrence occurrence, CancellationPolicy policy, Instant now) {
        if (occurrence.status() != OccurrenceStatus.CONFIRMED) {
            return RefundResult.notPaid(occurrence.id());
        }
        return payments.findSucceededByOccurrenceId(occurrence.id())
                .map(payment -> policy.evaluate(occurrence, payment.amount(), now))
                .orElse(RefundResult.notPaid(occurrence.id()));
    }

    RefundResult refund(BookingOccurrence occurrence, CancellationPolicy policy, Instant now) {
        return refund(occurrence, policy, now, RefundDestination.ORIGINAL, null);
    }

    /**
     * @param destination BALANCE puts a card or UPI refund in {@code customerId}'s balance at once instead of
     *                    sending it back through the gateway; a balance payment always goes back to the balance
     */
    RefundResult refund(BookingOccurrence occurrence, CancellationPolicy policy, Instant now,
                        RefundDestination destination, String customerId) {
        return refund(occurrence, policy, now, destination, customerId, "Refund for a cancelled visit");
    }

    /** As above; {@code note} is what the customer's Money statement says about a refund to the balance. */
    RefundResult refund(BookingOccurrence occurrence, CancellationPolicy policy, Instant now,
                        RefundDestination destination, String customerId, String note) {
        if (occurrence.status() != OccurrenceStatus.CONFIRMED) {
            return RefundResult.notPaid(occurrence.id());
        }
        Optional<PaymentRecord> paid = payments.findSucceededByOccurrenceId(occurrence.id());
        if (paid.isEmpty()) {
            return RefundResult.notPaid(occurrence.id());
        }
        PaymentRecord payment = paid.get();
        RefundResult result = policy.evaluate(occurrence, payment.amount(), now);
        give(payment, result.refundAmount(), now, destination, customerId, note);
        return result;
    }

    /**
     * Everything still refundable for one occurrence: the visit's payment and any paid extra time. A visit that was
     * extended has more than one payment, so anything refunding a started or finished visit must use this.
     */
    List<PaymentRecord> refundable(String bookingId, String occurrenceId) {
        return payments.findByBookingId(bookingId).stream()
                .filter(p -> p.occurrenceId().equals(occurrenceId) && p.status() == PaymentStatus.SUCCEEDED)
                .sorted(java.util.Comparator.comparing(PaymentRecord::createdAt))
                .toList();
    }

    /**
     * Gives back up to {@code amount} of what was paid for a CONFIRMED occurrence: the visit's payment first, then
     * extra time, each payment refunded once. Returns what was given back.
     */
    BigDecimal refundUpTo(String bookingId, BookingOccurrence occurrence, BigDecimal amount, Instant now,
                          RefundDestination destination, String customerId, String note) {
        if (occurrence.status() != OccurrenceStatus.CONFIRMED) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal left = amount;
        for (PaymentRecord payment : refundable(bookingId, occurrence.id())) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal part = left.min(payment.amount());
            give(payment, part, now, destination, customerId, note);
            left = left.subtract(part);
        }
        return amount.subtract(left);
    }

    private void give(PaymentRecord payment, BigDecimal refundAmount, Instant now, RefundDestination destination,
                      String customerId, String note) {
        RefundResult result = new RefundResult(payment.occurrenceId(), payment.amount(), refundAmount, "REFUND");
        if (result.refundAmount().signum() > 0 && destination == RefundDestination.BALANCE
                && payment.method() != PaymentMethod.BALANCE) {
            if (ledger == null || customerId == null) {
                throw new ValidationException("Refunds to the balance aren't available here");
            }
            ledger.record(customerId, List.of(LedgerEntry.credit(customerId, Bucket.CASH, EntryType.REFUND,
                    result.refundAmount(), "refund:" + RefundKeys.forPayment(payment).value(),
                    note, now, null)));
            payments.save(payment.refund(result.refundAmount(), now, RefundDestination.BALANCE));
            return;
        }
        if (result.refundAmount().signum() > 0) {
            PaymentGateway.Response response = gateway.refund(payment.gatewayReference(), result.refundAmount(),
                    RefundKeys.forPayment(payment));
            if (!response.approved()) {
                throw new PaymentGatewayException("Refund of payment " + payment.id()
                        + " was declined: " + response.declineReason());
            }
            payments.save(payment.refund(result.refundAmount(), now));
        }
    }
}
