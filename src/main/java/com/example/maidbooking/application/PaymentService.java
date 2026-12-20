package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.HoldExpiredException;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.payment.BalancePaymentStrategy;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentDetails;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pays one booking occurrence.
 * <ol>
 *   <li>Claim the Idempotency-Key. Same key + same request → return the first result, no new charge.
 *       Same key + different request, or the first one still running → 409.</li>
 *   <li>Check the occurrence is unpaid, let the method's strategy check the details, charge the gateway
 *       (outside the maid lock, so a slow gateway never blocks bookings).</li>
 *   <li>Confirm the occurrence under the maid lock. If it was cancelled or paid meanwhile, refund the
 *       charge in full and answer 409.</li>
 * </ol>
 * A declined charge is recorded as FAILED and stays bound to its key; retry with a new key.
 *
 * <p>Holds: an occurrence whose hold has lapsed is not charged (409 HOLD_EXPIRED). A charge that started
 * inside the hold but finishes after it still confirms if nobody has taken the slot meanwhile; otherwise
 * it is refunded in full and the answer is 409 HOLD_EXPIRED.
 */
public final class PaymentService {

    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final IdempotencyStore<String> idempotency;
    private final PaymentMethodStrategies methods;
    private final PaymentGateway gateway;
    private final MaidLockManager locks;
    private final Clock clock;

    public PaymentService(BookingRepository bookings, PaymentRepository payments, IdempotencyStore<String> idempotency,
                          PaymentMethodStrategies methods, PaymentGateway gateway, MaidLockManager locks, Clock clock) {
        this.bookings = bookings;
        this.payments = payments;
        this.idempotency = idempotency;
        this.methods = methods;
        this.gateway = gateway;
        this.locks = locks;
        this.clock = clock;
    }

    /**
     * Pays one visit. Without an {@code occurrenceId}, a booking of several visits (a weekly cart booking) has
     * every unpaid visit paid, one charge each, under keys made from the given one ({@code key#1}, {@code key#2},
     * ...), so a repeat pays nothing twice. The first decline stops it and is what comes back; otherwise the
     * first visit's payment does.
     */
    public PaymentOutcome pay(PayCommand command) {
        Booking booking = findBooking(command.bookingId()).expireLapsedHolds(clock.instant());
        if (command.occurrenceId() == null && booking.occurrences().size() > 1) {
            return payEvery(booking, command);
        }
        BookingOccurrence occurrence = command.occurrenceId() == null
                ? booking.soleOccurrence()
                : booking.occurrence(command.occurrenceId());
        Idempotent<String> outcome = Idempotent.run(idempotency, command.idempotencyKey(),
                fingerprint(booking, occurrence, command), "payment",
                () -> charge(booking, occurrence, command).id());
        return new PaymentOutcome(get(outcome.value()), outcome.replayed());
    }

    private PaymentOutcome payEvery(Booking booking, PayCommand command) {
        List<PaymentOutcome> outcomes = new ArrayList<>();
        List<BookingOccurrence> visits = booking.occurrences();
        for (int i = 0; i < visits.size(); i++) {
            BookingOccurrence visit = visits.get(i);
            IdempotencyKey key = new IdempotencyKey(command.idempotencyKey().value() + "#" + (i + 1));
            boolean paidUnderKey = payments.findByBookingId(booking.id()).stream()
                    .anyMatch(p -> key.equals(p.idempotencyKey()));
            if (visit.status() != OccurrenceStatus.PENDING_PAYMENT && !paidUnderKey) {
                continue; // paid some other way, cancelled or expired: nothing to pay here
            }
            PaymentOutcome outcome = pay(new PayCommand(booking.id(), visit.id(), command.method(), command.details(),
                    key));
            outcomes.add(outcome);
            if (outcome.payment().status() == PaymentStatus.FAILED) {
                return outcome;
            }
        }
        if (outcomes.isEmpty()) {
            throw new InvalidStateTransitionException("Booking " + booking.id() + " has no visit left to pay",
                    "NOTHING_TO_PAY");
        }
        return outcomes.get(0);
    }

    public PaymentRecord get(String paymentId) {
        return payments.findById(paymentId).orElseThrow(() -> new NotFoundException("Payment", paymentId));
    }

    /** Every payment attempt for a booking, oldest first, including declined and refunded ones. */
    public List<PaymentRecord> listForBooking(String bookingId) {
        findBooking(bookingId);
        return payments.findByBookingId(bookingId);
    }

    private PaymentRecord charge(Booking booking, BookingOccurrence occurrence, PayCommand command) {
        ensurePayable(occurrence);
        ChargeRequest request = methods.forMethod(command.method())
                .prepareCharge(detailsFor(booking, command), occurrence.price(), command.idempotencyKey());
        PaymentGateway.Response response = gateway.charge(request);
        Instant now = clock.instant();

        if (!response.approved()) {
            return payments.save(PaymentRecord.failed(booking.id(), occurrence.id(), command.method(),
                    occurrence.price(), response.declineReason(), command.idempotencyKey(), now));
        }
        PaymentRecord payment = payments.save(PaymentRecord.succeeded(booking.id(), occurrence.id(),
                command.method(), occurrence.price(), response.reference(), command.idempotencyKey(), now));
        try {
            locks.withLock(booking.maidId(), () -> bookings.save(confirm(booking.id(), occurrence.id())));
            return payment;
        } catch (HoldExpiredException expired) {
            refundInFull(payment, now);
            throw expired;
        } catch (InvalidStateTransitionException raced) {
            refundInFull(payment, now);
            throw new ConflictException("Occurrence " + occurrence.id()
                    + " changed while the payment was processing; the charge has been refunded");
        }
    }

    /**
     * Under the maid's lock. A hold that lapsed while the charge was running is honoured only if the slot
     * is still free; if someone else has booked it, the booking is saved as EXPIRED and the caller refunds.
     */
    private Booking confirm(String bookingId, String occurrenceId) {
        Instant now = clock.instant();
        Booking current = findBooking(bookingId);
        BookingOccurrence occurrence = current.occurrence(occurrenceId);
        if (occurrence.status() == OccurrenceStatus.PENDING_PAYMENT && current.holdLapsed(now)
                && !bookings.findActiveSlots(current.maidId(), occurrence.slot(), now).isEmpty()) {
            bookings.save(current.expireLapsedHolds(now));
            throw new HoldExpiredException(bookingId);
        }
        if (occurrence.status() == OccurrenceStatus.EXPIRED) {
            throw new HoldExpiredException(bookingId);
        }
        return current.confirm(occurrenceId);
    }

    private static void ensurePayable(BookingOccurrence occurrence) {
        if (occurrence.status() == OccurrenceStatus.CANCELLED) {
            throw new InvalidStateTransitionException("Occurrence " + occurrence.id() + " is cancelled and cannot be paid",
                    "ALREADY_CANCELLED");
        }
        if (occurrence.status() == OccurrenceStatus.CONFIRMED) {
            throw new InvalidStateTransitionException("Occurrence " + occurrence.id() + " is already paid", "ALREADY_PAID");
        }
        if (occurrence.status() == OccurrenceStatus.EXPIRED) {
            throw new HoldExpiredException(occurrence.id());
        }
    }

    private void refundInFull(PaymentRecord payment, Instant now) {
        PaymentGateway.Response response = gateway.refund(payment.gatewayReference(), payment.amount(),
                RefundKeys.forPayment(payment));
        if (!response.approved()) {
            throw new PaymentGatewayException("Automatic refund of payment " + payment.id()
                    + " was declined: " + response.declineReason());
        }
        payments.save(payment.refund(payment.amount(), now));
    }

    /** A balance payment is always taken from the booking's own customer, whatever the client sent. */
    private static PaymentDetails detailsFor(Booking booking, PayCommand command) {
        if (command.method() != PaymentMethod.BALANCE) {
            return new PaymentDetails(command.details());
        }
        Map<String, String> details = new java.util.HashMap<>(command.details() == null ? Map.of() : command.details());
        details.put(BalancePaymentStrategy.ACCOUNT, booking.customerId());
        return new PaymentDetails(details);
    }

        private Booking findBooking(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    /** Identifies "the same request": booking, occurrence, method and details (in a stable order). */
    private static String fingerprint(Booking booking, BookingOccurrence occurrence, PayCommand command) {
        return Fingerprint.of(booking.id(), occurrence.id(), command.method(),
                new PaymentDetails(command.details()).values());
    }
}
