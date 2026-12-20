package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.partner.Commission;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * The professional's side of a booking: her jobs, accepting or declining a booking, and starting (with the
 * customer's code) and completing each visit. Every change runs under the maid's lock, like booking and
 * cancelling, so it can't interleave with a customer's cancellation.
 *
 * <p>A decline, or giving up a job already accepted, hands the booking to the next professional who can do it
 * ({@link Dispatcher}); only when nobody can is it withdrawn, and the customer chooses a new time, a refund or Money
 * for every visit not yet started (refunded in full automatically if they don't choose in time), whatever the
 * notice: it is the professional's choice, so the customer loses nothing. Refunds go through the same
 * per-payment refund key as customer cancellations, so a payment is never refunded twice.
 */
public final class PartnerJobService {

    private final MaidRepository maids;
    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final Dispatcher dispatcher;
    private final MaidLockManager locks;
    private final Clock clock;
    private final RuleBook rules;
    private final BookingChangeStore progress;
    private final VisitPhotoGate photos;
    /** Told when a visit is completed, e.g. to pay a referral reward. Set once at wiring. */
    private volatile Consumer<Booking> onCompleted = booking -> { };

    /**
     * @param rules    each booking's commission comes from the version it was sold under
     * @param progress "On my way" and "I've arrived": a professional at the door may start a visit early
     * @param photos   the before photos a visit needs to start, and the after photos it needs to finish
     */
    public PartnerJobService(MaidRepository maids, BookingRepository bookings, PaymentRepository payments,
                             Dispatcher dispatcher, MaidLockManager locks, Clock clock, RuleBook rules,
                             BookingChangeStore progress, VisitPhotoGate photos) {
        this.maids = maids;
        this.bookings = bookings;
        this.payments = payments;
        this.dispatcher = dispatcher;
        this.locks = locks;
        this.clock = clock;
        this.rules = rules;
        this.progress = Objects.requireNonNull(progress, "progress");
        this.photos = Objects.requireNonNull(photos, "photos");
    }

    public void onVisitCompleted(Consumer<Booking> listener) {
        this.onCompleted = listener == null ? booking -> { } : listener;
    }

    /** The commission in force now, for new bookings. */
    public Commission commission() {
        return rules.current().partner().commission();
    }

    /**
     * Her jobs, earliest first: paid visits, and cancelled visits that had been paid (even if refunded since).
     * Unpaid and expired holds are not jobs.
     */
    public List<Job> jobs(String maidId) {
        if (maids.findById(maidId).isEmpty()) {
            throw new NotFoundException("Maid", maidId);
        }
        Instant now = clock.instant();
        return bookings.findAll().stream()
                .filter(booking -> booking.maidId().equals(maidId))
                .map(booking -> booking.expireLapsedHolds(now))
                .flatMap(booking -> jobsOf(booking).stream())
                .sorted(Comparator.comparing((Job job) -> job.occurrence().slot().start())
                        .thenComparing(job -> job.occurrence().id()))
                .toList();
    }

    /** PENDING → ACCEPTED (NOT_PAID, NOT_ACCEPTABLE); accepting again returns the booking unchanged. */
    public Booking accept(String bookingId) {
        return change(bookingId, Booking::accept);
    }

    /**
     * The professional turns down a booking they haven't accepted (ALREADY_ACCEPTED otherwise): it goes to the next
     * professional who can do it, or is withdrawn and the customer chooses a new time, a refund or Money. Repeating it
     * changes nothing.
     */
    public Dispatcher.Handover decline(String bookingId) {
        return decline(bookingId, null);
    }

    /** As {@link #decline(String)}, by {@code maidId} (null: whoever has it now). */
    public Dispatcher.Handover decline(String bookingId, String maidId) {
        String from = maidId == null ? find(bookingId).maidId() : maidId;
        return dispatcher.handOn(bookingId, from, Dispatcher.Reason.DECLINED);
    }

    /**
     * The professional can't do a job after all, accepted or not, as long as no visit is under way (VISIT_STARTED):
     * it goes to the next professional who can do it, or is withdrawn and the customer chooses a new time, a refund or
     * Money. {@code maidId} is who is giving it up (null: whoever has it now), so a repeat after the booking moved on changes nothing.
     */
    public Dispatcher.Handover giveUp(String bookingId, String maidId) {
        Instant now = clock.instant();
        Booking booking = find(bookingId).expireLapsedHolds(now);
        maidId = maidId == null ? booking.maidId() : maidId;
        if (booking.maidId().equals(maidId) && booking.occurrences().stream()
                .anyMatch(o -> o.isActive() && o.visitStatus() == VisitStatus.IN_PROGRESS)) {
            throw new InvalidStateTransitionException("A visit of booking " + bookingId + " is under way",
                    "VISIT_STARTED");
        }
        return dispatcher.handOn(bookingId, maidId, Dispatcher.Reason.GAVE_UP);
    }

    /**
     * Starts a visit with the customer's 4-digit code; see {@link Booking#startVisit}. Once the professional now on
     * the booking has said "I've arrived", it can start before the usual window. It needs the before photos
     * (BEFORE_PHOTOS_NEEDED), checked after the booking's own rules, so a repeat of a start that happened still passes.
     */
    public Booking startVisit(String bookingId, String occurrenceId, String code) {
        Instant now = clock.instant();
        return change(bookingId, booking -> {
            Booking started = booking.startVisit(occurrenceId, code, now, arrived(booking, occurrenceId));
            if (started != booking) {
                photos.require(booking, occurrenceId, PhotoKind.BEFORE);
            }
            return started;
        });
    }

    private boolean arrived(Booking booking, String occurrenceId) {
        return progress.progress(occurrenceId)
                .filter(p -> p.belongsTo(booking.maidId()))
                .map(p -> p.step() == VisitProgress.Step.ARRIVED)
                .orElse(false);
    }

    /**
     * IN_PROGRESS → COMPLETED (NOT_STARTED otherwise), once the after photos are in (AFTER_PHOTOS_NEEDED); completing
     * again returns the booking unchanged.
     */
    public Booking completeVisit(String bookingId, String occurrenceId) {
        Instant now = clock.instant();
        Booking completed = change(bookingId, booking -> {
            Booking done = booking.completeVisit(occurrenceId, now);
            if (done != booking) {
                photos.require(booking, occurrenceId, PhotoKind.AFTER);
            }
            return done;
        });
        onCompleted.accept(completed); // safe to repeat: listeners record each reward once
        return completed;
    }

    private Booking change(String bookingId, UnaryOperator<Booking> change) {
        Booking booking = find(bookingId);
        return locks.withLock(booking.maidId(), () -> {
            Booking current = find(bookingId).expireLapsedHolds(clock.instant());
            Booking updated = change.apply(current);
            return updated == current ? current : bookings.save(updated);
        });
    }

    private List<Job> jobsOf(Booking booking) {
        List<PaymentRecord> taken = payments.findByBookingId(booking.id()).stream()
                .filter(p -> p.status() == PaymentStatus.SUCCEEDED || p.status() == PaymentStatus.REFUNDED)
                .toList();
        Commission commission = rules.forBooking(booking).partner().commission();
        return booking.occurrences().stream()
                .map(occurrence -> {
                    List<PaymentRecord> paid = taken.stream()
                            .filter(p -> p.occurrenceId().equals(occurrence.id()))
                            .toList();
                    boolean isJob = occurrence.status() == OccurrenceStatus.CONFIRMED
                            || (occurrence.status() == OccurrenceStatus.CANCELLED && !paid.isEmpty());
                    if (!isJob) {
                        return null;
                    }
                    BigDecimal amountPaid = sum(paid, PaymentRecord::amount);
                    BigDecimal refunded = sum(paid, PaymentRecord::refundedAmount);
                    return new Job(booking, occurrence, amountPaid, refunded, commission.payout(
                            amountPaid.add(occurrence.coveredByPlatform()), refunded, occurrence.uncommissioned()));
                })
                .filter(Objects::nonNull)
                .toList();
    }

    private static BigDecimal sum(List<PaymentRecord> payments, Function<PaymentRecord, BigDecimal> amount) {
        return payments.stream()
                .map(amount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }
}
