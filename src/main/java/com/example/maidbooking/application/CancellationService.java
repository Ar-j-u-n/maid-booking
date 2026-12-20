package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.cancellation.CancellationPolicy;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Cancels one occurrence or the rest of a series. The occurrences are cancelled under the maid's lock,
 * which frees the slots at once; refunds for paid occurrences follow, sized by the cancellation rules of the
 * version the booking was sold under.
 */
public final class CancellationService {

    private final BookingRepository bookings;
    private final Refunds refunds;
    private final RuleBook rules;
    private final MaidLockManager locks;
    private final Clock clock;
    private final IdempotencyStore<CancellationResult> idempotency;

    public CancellationService(BookingRepository bookings, PaymentRepository payments, PaymentGateway gateway,
                               RuleBook rules, MaidLockManager locks, Clock clock,
                               IdempotencyStore<CancellationResult> idempotency) {
        this(bookings, payments, gateway, rules, locks, clock, idempotency, null);
    }

    /** @param ledger for refunds to the customer's balance ({@code refundTo: BALANCE}) */
    public CancellationService(BookingRepository bookings, PaymentRepository payments, PaymentGateway gateway,
                               RuleBook rules, MaidLockManager locks, Clock clock,
                               IdempotencyStore<CancellationResult> idempotency, WalletLedger ledger) {
        this.bookings = bookings;
        this.refunds = new Refunds(payments, gateway, ledger);
        this.rules = rules;
        this.locks = locks;
        this.clock = clock;
        this.idempotency = idempotency;
    }

    /**
     * Cancels once per key: sending the same cancellation again returns the first result (same refunds)
     * instead of a 409. {@code key} may be null.
     */
    public Idempotent<CancellationResult> cancel(CancelCommand command, IdempotencyKey key) {
        if (key == null) {
            return new Idempotent<>(cancel(command), false);
        }
        return Idempotent.run(idempotency, key, Fingerprint.of(command), "cancellation", () -> cancel(command));
    }

    public CancellationResult cancel(CancelCommand command) {
        Instant now = clock.instant();
        Booking booking = findBooking(command.bookingId());
        Cancelled cancelled = locks.withLock(booking.maidId(), () -> {
            Booking current = findBooking(booking.id()).expireLapsedHolds(now);
            List<BookingOccurrence> targets = scopeOf(command, current).select(current, command.occurrenceId(), now);
            Booking updated = bookings.save(current.cancel(targets.stream().map(BookingOccurrence::id).toList()));
            return new Cancelled(updated, targets);
        });
        CancellationPolicy policy = rules.forBooking(cancelled.booking()).cancellation();
        List<RefundResult> results = cancelled.targets().stream()
                .map(occurrence -> refunds.refund(occurrence, policy, now, command.refundTo(),
                        cancelled.booking().customerId()))
                .toList();
        return new CancellationResult(cancelled.booking(), results);
    }

    /**
     * What {@link #cancel(CancelCommand)} would refund now, without cancelling anything: for the "you'll get
     * ₹X back" line before the customer confirms. Refused the same way a cancellation would be.
     */
    public CancellationResult preview(CancelCommand command) {
        Instant now = clock.instant();
        Booking current = findBooking(command.bookingId()).expireLapsedHolds(now);
        List<BookingOccurrence> targets = scopeOf(command, current).select(current, command.occurrenceId(), now);
        current.cancel(targets.stream().map(BookingOccurrence::id).toList()); // throws if it can't be cancelled
        CancellationPolicy policy = rules.forBooking(current).cancellation();
        List<RefundResult> results = targets.stream().map(occurrence -> refunds.preview(occurrence, policy, now)).toList();
        return new CancellationResult(current, results);
    }

    private Booking findBooking(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    private record Cancelled(Booking booking, List<BookingOccurrence> targets) {
    }

    private static CancellationScope scopeOf(CancelCommand command, Booking booking) {
        return command.scope() == null ? CancellationScope.forBooking(booking) : command.scope();
    }
}
