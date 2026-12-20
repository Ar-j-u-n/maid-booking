package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.cancellation.CancellationPolicy;
import com.example.maidbooking.domain.cancellation.FullRefundCancellationPolicy;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Hands a booking on when its professional can't do it: they declined it, gave it up after accepting, or didn't
 * answer within the rules' time to accept. The next professional who could do it is asked, in {@link MaidRanking}
 * order: listed in the same city, offers every task, free for every visit still to come, and never passed over for
 * this booking before. They have to accept afresh; the customer's price doesn't change.
 *
 * <p>Only when nobody can take it is the booking withdrawn. Its visits not yet started are settled by the
 * {@link Settlement} in use: in the running app the customer chooses a new time, a refund or Money (refunded in full
 * automatically if they don't choose in time); by default they are refunded in full at once. Either way the customer
 * loses nothing. An unanswered booking nobody else can take stays with its professional (they may
 * still accept) until its first visit is less than the time to accept away; then it is withdrawn, so the customer
 * hears before the visit rather than at the door.
 *
 * <p>Each move runs under both professionals' locks, taken in a fixed order, re-reads the booking and checks the new
 * professional is still free, so a second hand-on, an acceptance or a customer's cancellation can't interleave with
 * it. Handing on is safe to repeat: a booking that already moved, or was withdrawn, is returned as it is.
 */
public final class Dispatcher {

    /** Why the booking is being handed on. */
    public enum Reason { DECLINED, GAVE_UP, NO_ANSWER }

    /**
     * What happened. {@code to} is who has the booking now: someone new when it was handed on, {@code from} when
     * nothing changed, null when it was withdrawn ({@code refunds} says what went back to the customer).
     */
    public record Handover(Booking booking, String from, String to, Reason reason, List<RefundResult> refunds) {

        public boolean handedOn() {
            return to != null && !to.equals(from);
        }

        public boolean withdrawn() {
            return to == null;
        }

        public BigDecimal totalRefunded() {
            return refunds.stream().map(RefundResult::refundAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /**
     * What happens to the money of visits withdrawn because nobody could take them. By default it is refunded in full
     * at once; the application lets the customer choose instead ({@code RecoveryService#hold}). Returns what was
     * refunded now.
     */
    @FunctionalInterface
    public interface Settlement {
        List<RefundResult> settle(Booking withdrawn, List<BookingOccurrence> visits, Reason reason, Instant now);
    }

    private static final CancellationPolicy FULL_REFUND = new FullRefundCancellationPolicy();

    private final MaidRepository maids;
    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final Refunds refunds;
    private final MaidLockManager locks;
    private final AvailabilityService availability;
    private final RuleBook rules;
    private final AuditTrail audit;
    private final Clock clock;
    private final ZoneId zone;
    private final MaidRanking ranking;
    private volatile Settlement settlement = this::refundInFull;

    public Dispatcher(MaidRepository maids, BookingRepository bookings, PaymentRepository payments,
                      PaymentGateway gateway, MaidLockManager locks, AvailabilityService availability, RuleBook rules,
                      AuditTrail audit, Clock clock, ZoneId zone) {
        this.maids = maids;
        this.bookings = bookings;
        this.payments = payments;
        this.refunds = new Refunds(payments, gateway);
        this.locks = locks;
        this.availability = availability;
        this.rules = rules;
        this.audit = audit;
        this.clock = clock;
        this.zone = zone;
        this.ranking = new MaidRanking(availability, zone);
    }

    /** How withdrawn visits are settled from now on (set once at wiring); null restores the full refund. */
    public void settleWithdrawalsWith(Settlement settlement) {
        this.settlement = settlement == null ? this::refundInFull : settlement;
    }

    /**
     * Takes the booking off {@code fromMaidId} and gives it to the best professional who can do it, or withdraws it
     * with a full refund when nobody can. A decline of an accepted booking is refused (409 ALREADY_ACCEPTED).
     */
    public Handover handOn(String bookingId, String fromMaidId, Reason reason) {
        Instant now = clock.instant();
        Booking booking = find(bookingId).expireLapsedHolds(now);
        Optional<Handover> settled = settled(booking, fromMaidId, reason);
        if (settled.isPresent()) {
            return settled.get();
        }
        if (movable(booking, now)) {
            for (Maid candidate : candidates(booking, now)) {
                Handover result = inOrder(fromMaidId, candidate.id(), () -> {
                    Booking fresh = find(bookingId).expireLapsedHolds(now);
                    Optional<Handover> done = settled(fresh, fromMaidId, reason);
                    if (done.isPresent()) {
                        return done.get();
                    }
                    Maid current = maids.findById(candidate.id()).orElse(null);
                    if (current == null || !current.isListed()
                            || !freeFor(current, fresh.declinable(now), fresh.isBoosted())) {
                        return null; // taken meanwhile: try the next one
                    }
                    return new Handover(bookings.save(fresh.reassignTo(candidate.id(), now)), fromMaidId,
                            candidate.id(), reason, List.of());
                });
                if (result != null) {
                    if (result.handedOn()) {
                        audit.record(null, "BOOKING_HANDED_ON", "booking", bookingId,
                                Map.of("from", fromMaidId, "to", result.to(), "reason", reason.name()));
                    }
                    return result;
                }
            }
        }
        if (reason == Reason.NO_ANSWER && !dueSoon(booking, now)) {
            return new Handover(booking, fromMaidId, fromMaidId, reason, List.of());
        }
        return withdraw(bookingId, fromMaidId, reason, now);
    }

    /**
     * Hands on every paid booking whose professional hasn't answered within the rules' time to accept. Run on a
     * timer; each booking is handled on its own, so one that fails doesn't stop the rest.
     */
    public List<Handover> handOnUnanswered() {
        Instant now = clock.instant();
        Duration within = rules.current().partner().acceptWithin();
        return bookings.findAll().stream()
                .map(b -> b.expireLapsedHolds(now))
                .filter(b -> b.partnerDecision() == PartnerDecision.PENDING)
                .filter(b -> !b.declinable(now).isEmpty())
                .filter(b -> askedAt(b).map(at -> !at.plus(within).isAfter(now)).orElse(false))
                .map(b -> handOn(b.id(), b.maidId(), Reason.NO_ANSWER))
                .toList();
    }

    /** Who could take the booking now, best first. */
    List<Maid> candidates(Booking booking, Instant now) {
        List<BookingOccurrence> toCome = booking.declinable(now);
        if (toCome.isEmpty()) {
            return List.of();
        }
        Maid from = maids.findById(booking.maidId()).orElse(null);
        String address = booking.customer() == null ? "" : booking.customer().address().toLowerCase(Locale.ROOT);
        Predicate<Maid> near = m -> !m.locality().isBlank()
                && (address.contains(m.locality().toLowerCase(Locale.ROOT))
                || (from != null && m.locality().equalsIgnoreCase(from.locality())));
        List<Maid> free = maids.findAll().stream()
                .filter(Maid::isListed)
                .filter(m -> from == null || m.isIn(from.city()))
                .filter(m -> !m.id().equals(booking.maidId()))
                .filter(m -> !booking.dispatch().passedOver(m.id()))
                .filter(m -> booking.requiredSkills().stream().allMatch(m::offers))
                .filter(m -> freeFor(m, toCome, booking.isBoosted()))
                .toList();
        LocalDate day = toCome.get(0).slot().start().atZone(zone).toLocalDate();
        return ranking.rank(free, near, day);
    }

    /** A handover already decided: the booking moved, was withdrawn, or (no answer) was accepted meanwhile. */
    private static Optional<Handover> settled(Booking booking, String fromMaidId, Reason reason) {
        if (!booking.maidId().equals(fromMaidId)) {
            return Optional.of(new Handover(booking, fromMaidId, booking.maidId(), reason, List.of()));
        }
        if (booking.partnerDecision() == PartnerDecision.DECLINED) {
            return Optional.of(new Handover(booking, fromMaidId, null, reason, List.of()));
        }
        if (booking.partnerDecision() == PartnerDecision.ACCEPTED) {
            if (reason == Reason.DECLINED) {
                throw new InvalidStateTransitionException("Booking " + booking.id() + " was already accepted",
                        "ALREADY_ACCEPTED");
            }
            if (reason == Reason.NO_ANSWER) {
                return Optional.of(new Handover(booking, fromMaidId, fromMaidId, reason, List.of()));
            }
        }
        return Optional.empty();
    }

    /** Something is left to do and nothing has started, so another professional can take all of it. */
    private static boolean movable(Booking booking, Instant now) {
        return !booking.declinable(now).isEmpty()
                && booking.occurrences().stream().noneMatch(o -> o.isActive() && o.visitStarted());
    }

    private boolean dueSoon(Booking booking, Instant now) {
        Duration within = rules.current().partner().acceptWithin();
        return booking.declinable(now).stream().map(o -> o.slot().start()).min(Comparator.naturalOrder())
                .map(start -> !now.plus(within).isBefore(start)).orElse(true);
    }

    private Handover withdraw(String bookingId, String fromMaidId, Reason reason, Instant now) {
        Withdrawn withdrawn = locks.withLock(fromMaidId, () -> {
            Booking current = find(bookingId).expireLapsedHolds(now);
            if (!current.maidId().equals(fromMaidId) || current.partnerDecision() == PartnerDecision.DECLINED) {
                return new Withdrawn(current, List.of(), false);
            }
            List<BookingOccurrence> targets = current.declinable(now);
            return new Withdrawn(bookings.save(current.withdraw(now)), targets, true);
        });
        List<RefundResult> results = withdrawn.targets().isEmpty() ? List.of()
                : settlement.settle(withdrawn.booking(), withdrawn.targets(), reason, now);
        Booking booking = withdrawn.booking();
        String to = booking.partnerDecision() == PartnerDecision.DECLINED ? null : booking.maidId();
        Handover handover = new Handover(booking, fromMaidId, to, reason, results);
        if (withdrawn.changed()) {
            audit.record(null, "BOOKING_WITHDRAWN", "booking", bookingId, Map.of("from", fromMaidId,
                    "reason", reason.name(), "refunded", handover.totalRefunded().toPlainString()));
        }
        return handover;
    }

    private List<RefundResult> refundInFull(Booking withdrawn, List<BookingOccurrence> visits, Reason reason,
                                            Instant now) {
        return visits.stream().map(occurrence -> refunds.refund(occurrence, FULL_REFUND, now)).toList();
    }

    /** When the professional who has it now was asked: when it was handed to them, else when it was first paid. */
    private Optional<Instant> askedAt(Booking booking) {
        if (booking.dispatch().askedAt() != null) {
            return Optional.of(booking.dispatch().askedAt());
        }
        return payments.findByBookingId(booking.id()).stream()
                .filter(p -> p.status() == PaymentStatus.SUCCEEDED || p.status() == PaymentStatus.REFUNDED)
                .map(PaymentRecord::createdAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder());
    }

    /** Free for every visit; a boosted booking may also go to someone open to boosts outside their hours. */
    private boolean freeFor(Maid maid, List<BookingOccurrence> visits, boolean boosted) {
        return visits.stream().allMatch(o -> availability.isAvailable(maid, o.slot(), boosted));
    }

    private <T> T inOrder(String a, String b, Supplier<T> action) {
        String first = a.compareTo(b) <= 0 ? a : b;
        String second = first.equals(a) ? b : a;
        return locks.withLock(first, () -> locks.withLock(second, action));
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    private record Withdrawn(Booking booking, List<BookingOccurrence> targets, boolean changed) {
    }
}
