package com.example.maidbooking.application;

import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.payment.BalancePaymentStrategy;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentDetails;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Charges and refunds that aren't a visit's first payment: a new price for a moved visit, more time during one.
 * Each charge is recorded against the visit (so the professional's payout counts it) under its own key, and each
 * refund uses the payment's single refund key ({@link RefundKeys}), so nothing is charged or refunded twice.
 */
final class PaymentMoves {

    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final PaymentMethodStrategies methods;
    private final WalletLedger ledger;

    PaymentMoves(PaymentRepository payments, PaymentGateway gateway, PaymentMethodStrategies methods,
                 WalletLedger ledger) {
        this.payments = payments;
        this.gateway = gateway;
        this.methods = methods;
        this.ledger = ledger;
    }

    /**
     * Charges {@code amount} for one visit; a payment made under {@code key} before is returned as it was. A decline
     * is recorded and refused (409 PAYMENT_DECLINED). A balance payment is always taken from {@code customerId}.
     */
    PaymentRecord charge(String bookingId, String occurrenceId, String customerId, PaymentMethod method,
                         Map<String, String> details, BigDecimal amount, IdempotencyKey key, Instant now) {
        PaymentRecord before = payments.findByBookingId(bookingId).stream()
                .filter(p -> key.equals(p.idempotencyKey()))
                .findFirst().orElse(null);
        if (before != null && before.status() != PaymentStatus.FAILED) {
            return before;
        }
        Map<String, String> sent = new HashMap<>(details == null ? Map.of() : details);
        if (method == PaymentMethod.BALANCE) {
            sent.put(BalancePaymentStrategy.ACCOUNT, customerId);
        }
        ChargeRequest request = methods.forMethod(method).prepareCharge(new PaymentDetails(sent), amount, key);
        PaymentGateway.Response response = gateway.charge(request);
        if (!response.approved()) {
            payments.save(PaymentRecord.failed(bookingId, occurrenceId, method, amount, response.declineReason(), key,
                    now));
            throw new ConflictException(Words.say("payment.didntGoThrough", "reason", response.declineReason()),
                    "PAYMENT_DECLINED");
        }
        return payments.save(PaymentRecord.succeeded(bookingId, occurrenceId, method, amount, response.reference(),
                key, now));
    }

    /** All of {@code payment} back to where it came from. Already refunded: nothing happens. */
    void refundToOrigin(PaymentRecord payment, Instant now) {
        PaymentRecord current = payments.findById(payment.id()).orElse(payment);
        if (current.status() != PaymentStatus.SUCCEEDED) {
            return;
        }
        PaymentGateway.Response response = gateway.refund(current.gatewayReference(), current.amount(),
                RefundKeys.forPayment(current));
        if (!response.approved()) {
            throw new PaymentGatewayException("Refund of payment " + current.id() + " was declined: "
                    + response.declineReason());
        }
        payments.save(current.refund(current.amount(), now));
    }

    /** As {@link #refundToOrigin(PaymentRecord, Instant)}, by id; an unknown id refunds nothing. */
    void refundToOrigin(String paymentId, Instant now) {
        payments.findById(paymentId).ifPresent(payment -> refundToOrigin(payment, now));
    }

    /**
     * All of {@code payment} to {@code customerId}'s Money at once (a balance payment goes back to the balance
     * anyway). Already refunded: nothing happens.
     */
    void refundToMoney(PaymentRecord payment, String customerId, String note, Instant now) {
        PaymentRecord current = payments.findById(payment.id()).orElse(payment);
        if (current.status() != PaymentStatus.SUCCEEDED) {
            return;
        }
        if (current.method() == PaymentMethod.BALANCE) {
            refundToOrigin(current, now);
            return;
        }
        ledger.record(customerId, List.of(LedgerEntry.credit(customerId, Bucket.CASH, EntryType.REFUND,
                current.amount(), "refund:" + RefundKeys.forPayment(current).value(), note, now, null)));
        payments.save(current.refund(current.amount(), now, RefundDestination.BALANCE));
    }

    /** The visit's paid payments that haven't been refunded, oldest first. */
    List<PaymentRecord> paid(String bookingId, String occurrenceId) {
        return payments.findByBookingId(bookingId).stream()
                .filter(p -> p.occurrenceId().equals(occurrenceId) && p.status() == PaymentStatus.SUCCEEDED)
                .toList();
    }
}
