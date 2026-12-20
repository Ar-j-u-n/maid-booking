package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.Reschedule;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.rules.Surcharge;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Moves a paid visit to another time, until {@link BookingChangeRules#rescheduleNotice()} before it starts and at
 * most {@link BookingChangeRules#maxReschedules()} times.
 *
 * <p>Who: the same professional when they are free then (they keep the booking as accepted and hear of the move at
 * once). When they aren't, and this is the booking's only visit still to come, whoever else could do it, best first:
 * the booking is handed to them and they are asked afresh, as when a professional declines. A weekly booking keeps its
 * professional, so a time they aren't free isn't offered.
 *
 * <p>Price: only the busy-time charge can change (with its GST). When the new time costs more, the customer pays the
 * new price and the old payment goes back to where it came from; when it costs less, the old payment goes to their
 * Money and the new price is taken from there, so the difference stays in Money. Either way the visit keeps exactly one
 * payment that isn't refunded, which is what cancellations and payouts read.
 *
 * <p>Each move runs under the professionals' locks (two taken in a fixed order when it changes hands) and checks the
 * time is still free, so it can't clash with a booking or another move. With an Idempotency-Key a repeat returns the
 * booking as moved, without moving or charging again.
 */
public final class RescheduleService {

    /** Whether the visit can be moved now; {@code reason} says why not, in words for the customer. */
    public record Check(boolean allowed, String reason, Instant deadline) {
    }

    /** The times on offer, in the cart's shape. */
    public record Times(String occurrenceId, List<CartService.DayView> days, String note) {
    }

    /**
     * What moving to {@code start} would mean: the new price, the difference ({@code payNeeded} when there's more to
     * pay, so the app asks how), and whether the same professional comes.
     */
    public record Quote(Instant start, String when, BigDecimal price, BigDecimal difference, String differenceLabel,
                        boolean payNeeded, boolean sameProfessional, String note) {
    }

    /** {@code method} and {@code details}: how to pay when the new time costs more; ignored otherwise. */
    public record Command(String bookingId, String occurrenceId, Instant start, PaymentMethod method,
                          Map<String, String> details) {
    }

    private record Plan(TimeSlot slot, BigDecimal price, BigDecimal surcharge, BigDecimal difference, Maid to) {
    }

    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final AvailabilityService availability;
    private final Dispatcher dispatcher;
    private final RuleBook rules;
    private final MaidLockManager locks;
    private final BookingChangeStore store;
    private final PaymentMoves moves;
    private final IdempotencyStore<String> idempotency;
    private final AuditTrail audit;
    private final BookingChangeRules changeRules;
    private final Clock clock;
    private final ZoneId zone;

    RescheduleService(BookingRepository bookings, MaidRepository maids, AvailabilityService availability,
                      Dispatcher dispatcher, RuleBook rules, MaidLockManager locks, BookingChangeStore store,
                      PaymentMoves moves, IdempotencyStore<String> idempotency, AuditTrail audit,
                      BookingChangeRules changeRules, Clock clock, ZoneId zone) {
        this.bookings = bookings;
        this.maids = maids;
        this.availability = availability;
        this.dispatcher = dispatcher;
        this.rules = rules;
        this.locks = locks;
        this.store = store;
        this.moves = moves;
        this.idempotency = idempotency;
        this.audit = audit;
        this.changeRules = changeRules;
        this.clock = clock;
        this.zone = zone;
    }

    /** Whether {@code occurrence} can be moved at {@code now}. */
    public Check check(Booking booking, BookingOccurrence occurrence, Instant now) {
        Instant deadline = occurrence.slot().start().minus(changeRules.rescheduleNotice());
        String reason = null;
        if (occurrence.status() == OccurrenceStatus.CANCELLED || occurrence.status() == OccurrenceStatus.EXPIRED) {
            reason = Words.say("changes.reschedule.thisVisitCancelled");
        } else if (booking.partnerDecision() == PartnerDecision.DECLINED) {
            reason = Words.say("changes.reschedule.thisBookingWasWithdrawn");
        } else if (occurrence.visitStatus() != VisitStatus.SCHEDULED) {
            reason = Words.say("changes.reschedule.thisVisitHasStarted");
        } else if (occurrence.status() != OccurrenceStatus.CONFIRMED) {
            reason = Words.say("changes.reschedule.payVisitFirst");
        } else if (now.isAfter(deadline)) {
            reason = Words.say("changes.reschedule.tooLate", "notice", ahead(changeRules.rescheduleNoticeMinutes()));
        } else if (moved(booking, occurrence) >= changeRules.maxReschedules()) {
            reason = Words.say("changes.reschedule.tooOften",
                    "times", Labels.plural(changeRules.maxReschedules(), "time", "times"));
        }
        return new Check(reason == null, reason, deadline);
    }

    /** The times this visit can move to. */
    public Times times(String bookingId, String occurrenceId) {
        Instant now = clock.instant();
        Booking booking = find(bookingId).expireLapsedHolds(now);
        BookingOccurrence occurrence = booking.occurrence(occurrenceId);
        require(booking, occurrence, now);
        Maid maid = maids.findById(booking.maidId()).orElse(null);
        RuleSet current = rules.current();
        PricingRules pricing = rules.forBooking(booking).pricing();
        List<CartService.DayView> days = ChangeTimes.days(current.slots(), now, zone, occurrence.slot().duration(),
                slot -> {
                    if (slot.start().equals(occurrence.slot().start()) || who(booking, occurrence, maid, slot, now)
                            .isEmpty()) {
                        return Optional.empty();
                    }
                    BigDecimal difference = difference(booking, occurrence, pricing, slot.start());
                    return Optional.of(difference.signum() == 0 ? "" : (difference.signum() > 0 ? "+" : "-")
                            + Labels.rupees(difference.abs()));
                });
        return new Times(occurrence.id(), days, Words.say("changes.reschedule.note"));
    }

    /** What moving to {@code start} would cost and who would come. Changes nothing. */
    public Quote quote(String bookingId, String occurrenceId, Instant start) {
        Instant now = clock.instant();
        Booking booking = find(bookingId).expireLapsedHolds(now);
        BookingOccurrence occurrence = booking.occurrence(occurrenceId);
        require(booking, occurrence, now);
        Plan plan = plan(booking, occurrence, start, now);
        return quoteOf(plan, booking);
    }

    /** Moves the visit; see the class description. 409s: SLOT_TAKEN, RESCHEDULE_CLOSED, RESCHEDULE_LIMIT and more. */
    public Idempotent<Booking> reschedule(Command command, IdempotencyKey key) {
        Objects.requireNonNull(key, "key");
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint(command), "reschedule",
                () -> move(command, key).id());
        return new Idempotent<>(find(command.bookingId()).expireLapsedHolds(clock.instant()), outcome.replayed());
    }

    /** How many times this visit has been moved. */
    public long moved(Booking booking, BookingOccurrence occurrence) {
        return store.reschedulesOf(booking.id()).stream()
                .filter(r -> r.occurrenceId().equals(occurrence.id())).count();
    }

    private Reschedule move(Command command, IdempotencyKey key) {
        Instant now = clock.instant();
        Booking booking = find(command.bookingId()).expireLapsedHolds(now);
        BookingOccurrence occurrence = booking.occurrence(command.occurrenceId());
        require(booking, occurrence, now);
        Plan plan = plan(booking, occurrence, command.start(), now);
        PaymentRecord old = moves.paid(booking.id(), occurrence.id()).stream().findFirst()
                .orElseThrow(() -> new InvalidStateTransitionException(Words.say("changes.reschedule.payVisitFirst2"), "NOT_PAID"));

        PaymentRecord paidMore = null;
        if (plan.difference().signum() > 0) {
            if (command.method() == null) {
                throw ValidationException.field("method", Words.say("changes.reschedule.payMore",
                        "amount", Labels.rupees(plan.difference())));
            }
            paidMore = moves.charge(booking.id(), occurrence.id(), booking.customerId(), command.method(),
                    command.details(), plan.price(), new IdempotencyKey(key.value() + "#new"), now);
        }
        try {
            String from = booking.maidId();
            String to = plan.to() == null ? from : plan.to().id();
            boolean boosted = booking.isBoosted();
            inOrder(from, to, () -> {
                Booking fresh = find(booking.id()).expireLapsedHolds(now);
                BookingOccurrence current = fresh.occurrence(occurrence.id());
                require(fresh, current, now);
                Maid maid = maids.findById(to).filter(Maid::isListed).orElse(null);
                if (maid == null || !freeFor(maid, plan.slot(), current, fresh.maidId().equals(to), boosted)) {
                    throw new ConflictException(Words.say("changes.reschedule.someoneJustTookThat"), "SLOT_TAKEN");
                }
                Booking moved = to.equals(fresh.maidId()) ? fresh : fresh.reassignTo(to, now);
                return bookings.save(moved.moveVisit(current.id(), plan.slot(), plan.price(), plan.surcharge()));
            });
        } catch (RuntimeException failed) {
            if (paidMore != null) {
                moves.refundToOrigin(paidMore, now);
            }
            throw failed;
        }
        if (plan.difference().signum() > 0) {
            moves.refundToOrigin(old, now);
        } else if (plan.difference().signum() < 0) {
            moves.refundToMoney(old, booking.customerId(), Words.say("changes.reschedule.visitMovedQuieterTime"), now);
            moves.charge(booking.id(), occurrence.id(), booking.customerId(), PaymentMethod.BALANCE, null, plan.price(),
                    new IdempotencyKey(key.value() + "#new"), now);
        }
        Reschedule reschedule = store.save(new Reschedule(UUID.randomUUID().toString(), booking.id(), occurrence.id(),
                occurrence.slot().start(), plan.slot().start(), booking.maidId(),
                plan.to() == null ? booking.maidId() : plan.to().id(), plan.difference(), now));
        audit.record(null, "VISIT_RESCHEDULED", "booking", booking.id(), Map.of("occurrenceId", occurrence.id(),
                "from", occurrence.slot().start().toString(), "to", plan.slot().start().toString(),
                "difference", plan.difference().toPlainString(), "maid", reschedule.maidAfter()));
        return reschedule;
    }

    private void require(Booking booking, BookingOccurrence occurrence, Instant now) {
        Check check = check(booking, occurrence, now);
        if (check.allowed()) {
            return;
        }
        String code = occurrence.status() == OccurrenceStatus.CANCELLED
                || occurrence.status() == OccurrenceStatus.EXPIRED ? "ALREADY_CANCELLED"
                : booking.partnerDecision() == PartnerDecision.DECLINED ? "ALREADY_CANCELLED"
                : occurrence.visitStatus() != VisitStatus.SCHEDULED ? "VISIT_STARTED"
                : occurrence.status() != OccurrenceStatus.CONFIRMED ? "NOT_PAID"
                : now.isAfter(check.deadline()) ? "RESCHEDULE_CLOSED" : "RESCHEDULE_LIMIT";
        throw new InvalidStateTransitionException(check.reason(), code);
    }

    private Plan plan(Booking booking, BookingOccurrence occurrence, Instant start, Instant now) {
        if (start == null) {
            throw ValidationException.field("start", Words.say("changes.reschedule.pickNewTime"));
        }
        RuleSet current = rules.current();
        TimeSlot slot = TimeSlot.of(start, start.plus(occurrence.slot().duration()));
        if (start.equals(occurrence.slot().start())) {
            throw ValidationException.field("start", Words.say("changes.reschedule.thatTimeBookedPick"));
        }
        Instant last = now.atZone(zone).toLocalDate().plusDays(current.slots().daysAhead()).atStartOfDay(zone)
                .toInstant();
        if (start.isBefore(now.plus(current.slots().minLead())) || !start.isBefore(last)
                || !ChangeTimes.onGrid(current.slots(), start, zone, occurrence.slot().duration())) {
            throw ValidationException.field("start", Words.say("changes.reschedule.thatTimeIsnOffer"));
        }
        Maid maid = maids.findById(booking.maidId()).orElse(null);
        Optional<Maid> who = who(booking, occurrence, maid, slot, now);
        if (who.isEmpty()) {
            throw new ConflictException(Words.say("changes.reschedule.nobodyFreeThenPick"), "SLOT_TAKEN");
        }
        PricingRules pricing = rules.forBooking(booking).pricing();
        BigDecimal difference = difference(booking, occurrence, pricing, start);
        BigDecimal surcharge = pricing.surchargeFor(start, zone).map(Surcharge::amount)
                .orElse(BigDecimal.ZERO.setScale(2));
        Maid to = who.get().id().equals(booking.maidId()) ? null : who.get();
        return new Plan(slot, occurrence.price().add(difference), surcharge, difference, to);
    }

    /** The same professional if free then; otherwise, for the only visit left, the best other one who is. */
    private Optional<Maid> who(Booking booking, BookingOccurrence occurrence, Maid maid, TimeSlot slot, Instant now) {
        if (maid != null && maid.isListed() && freeFor(maid, slot, occurrence, true, booking.isBoosted())) {
            return Optional.of(maid);
        }
        List<BookingOccurrence> toCome = booking.declinable(now);
        if (toCome.size() != 1 || !toCome.get(0).id().equals(occurrence.id())) {
            return Optional.empty();
        }
        Booking moved = booking.moveVisit(occurrence.id(), slot, occurrence.price(), occurrence.surcharge());
        return dispatcher.candidates(moved, now).stream().findFirst();
    }

    /** Free for {@code slot}; their own booking of this visit doesn't count against it. */
    private boolean freeFor(Maid maid, TimeSlot slot, BookingOccurrence occurrence, boolean hasIt, boolean boosted) {
        List<TimeSlot> busy = new ArrayList<>(availability.busySlots(maid, slot));
        if (hasIt) {
            busy.remove(occurrence.slot());
        }
        return maid.isAvailableFor(slot, busy, boosted);
    }

    /**
     * What the new time costs more (or less): the change in the busy-time charge. A cart visit's charge is before GST,
     * so its GST moves with it; an older visit's charge has GST inside it.
     */
    private BigDecimal difference(Booking booking, BookingOccurrence occurrence, PricingRules pricing, Instant start) {
        BigDecimal now = pricing.surchargeFor(start, zone).map(Surcharge::amount).orElse(BigDecimal.ZERO.setScale(2));
        BigDecimal before = occurrence.surcharge();
        BigDecimal difference = now.subtract(before);
        if (!booking.tasks().isEmpty()) {
            difference = difference.add(pricing.gstOn(now).subtract(pricing.gstOn(before)));
        }
        return difference.setScale(2);
    }

    private Quote quoteOf(Plan plan, Booking booking) {
        BigDecimal difference = plan.difference();
        String label = difference.signum() == 0 ? Words.say("changes.reschedule.samePrice")
                : difference.signum() > 0 ? Words.say("changes.reschedule.more", "amount", Labels.rupees(difference))
                : Words.say("changes.reschedule.back", "amount", Labels.rupees(difference.abs()));
        var local = plan.slot().start().atZone(zone);
        String when = Words.say("booking.display.when",
                "day", Labels.day(local.toLocalDate(), clock.instant().atZone(zone).toLocalDate()),
                "time", Labels.time(local.toLocalTime()));
        String note = plan.to() == null ? Words.say("changes.reschedule.yourProfessionalStaysSame")
                : Words.say("changes.reschedule.someoneElse", "name", plan.to().name());
        return new Quote(plan.slot().start(), when, plan.price(), difference, label, difference.signum() > 0,
                plan.to() == null, note);
    }

    /** {@code 2 hours}, {@code 90 mins}. */
    static String ahead(int minutes) {
        return minutes % 60 == 0 ? Labels.plural(minutes / 60, "hour", "hours") : Labels.minutes(minutes);
    }

    private <T> T inOrder(String a, String b, Supplier<T> action) {
        if (a.equals(b)) {
            return locks.withLock(a, action);
        }
        String first = a.compareTo(b) <= 0 ? a : b;
        String second = first.equals(a) ? b : a;
        return locks.withLock(first, () -> locks.withLock(second, action));
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    private static String fingerprint(Command command) {
        Map<String, String> details = new TreeMap<>(command.details() == null ? Map.of() : command.details());
        return command.bookingId() + "|" + command.occurrenceId() + "|" + command.start() + "|" + command.method()
                + "|" + details;
    }
}
