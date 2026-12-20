package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.cancellation.CancellationPolicy;
import com.example.maidbooking.domain.cancellation.FullRefundCancellationPolicy;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Visits we couldn't serve, and the customer's choice of what happens to their money ({@link Recovery}). A withdrawal
 * by the {@link Dispatcher} (nobody else could take it) and a cancellation by an admin for the company both end here:
 * the visits are cancelled at once, so the time is free again, but their payments stay as they are until the customer
 * chooses a new time, a refund or Money. Not chosen in {@link BookingChangeRules#choiceWindow()}: refunded.
 *
 * <p>Choosing runs once per booking (under a lock of its own); a repeat of the same choice returns it, another choice
 * is refused (409 RECOVERY_SETTLED). Every refund uses the payment's single refund key and every new payment a key of
 * this recovery, so a retry after a failure part-way never moves money twice.
 */
public final class RecoveryService {

    /** An admin's cancellation for the company: the booking, and the recovery if anything was paid (null if not). */
    public record CompanyCancellation(Booking booking, Recovery recovery) {
    }

    /** The times the customer can choose for the visits again. */
    public record Times(List<CartService.DayView> days, String note) {
    }

    private static final CancellationPolicy FULL_REFUND = new FullRefundCancellationPolicy();

    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final Refunds refunds;
    private final WalletLedger ledger;
    private final Dispatcher dispatcher;
    private final BookingService bookingService;
    private final PaymentService paymentService;
    private final RuleBook rules;
    private final MaidLockManager locks;
    private final BookingChangeStore store;
    private final AuditTrail audit;
    private final BookingChangeRules changeRules;
    private final Consumer<Booking> notify;
    private final Clock clock;
    private final ZoneId zone;

    RecoveryService(BookingRepository bookings, PaymentRepository payments, Refunds refunds, WalletLedger ledger,
                    Dispatcher dispatcher, BookingService bookingService, PaymentService paymentService,
                    RuleBook rules, MaidLockManager locks, BookingChangeStore store, AuditTrail audit,
                    BookingChangeRules changeRules, Consumer<Booking> notify, Clock clock, ZoneId zone) {
        this.bookings = bookings;
        this.payments = payments;
        this.refunds = refunds;
        this.ledger = ledger;
        this.dispatcher = dispatcher;
        this.bookingService = bookingService;
        this.paymentService = paymentService;
        this.rules = rules;
        this.locks = locks;
        this.store = store;
        this.audit = audit;
        this.changeRules = changeRules;
        this.notify = notify;
        this.clock = clock;
        this.zone = zone;
    }

    /**
     * For the {@link Dispatcher}: the withdrawn {@code visits} keep their payments until the customer chooses.
     * Nothing is refunded now, so the list is empty.
     */
    public List<RefundResult> hold(Booking booking, List<BookingOccurrence> visits, Dispatcher.Reason reason,
                                   Instant now) {
        Recovery.Cause cause = switch (reason) {
            case DECLINED -> Recovery.Cause.PROFESSIONAL_DECLINED;
            case GAVE_UP -> Recovery.Cause.PROFESSIONAL_GAVE_UP;
            case NO_ANSWER -> Recovery.Cause.NO_ANSWER;
        };
        open(booking, visits, cause, now);
        return List.of();
    }

    /**
     * An admin cancels every visit still to come for the company (the reason is required and audited). The customer
     * then chooses, as when a professional withdraws. 409 NOTHING_TO_CANCEL when no visit is left to cancel.
     */
    public CompanyCancellation cancelForCompany(Principal admin, String bookingId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw ValidationException.field("reason", "Say why the visit is being cancelled");
        }
        Instant now = clock.instant();
        Booking first = find(bookingId);
        Booking[] saved = new Booking[1];
        List<BookingOccurrence> targets = locks.withLock(first.maidId(), () -> {
            Booking current = find(bookingId).expireLapsedHolds(now);
            List<BookingOccurrence> toCome = current.declinable(now).stream()
                    .filter(o -> !o.visitStarted()).toList();
            if (toCome.isEmpty()) {
                throw new InvalidStateTransitionException("Nothing is left to cancel on this booking",
                        "NOTHING_TO_CANCEL");
            }
            saved[0] = bookings.save(current.cancel(toCome.stream().map(BookingOccurrence::id).toList()));
            return toCome;
        });
        Recovery recovery = open(saved[0], targets, Recovery.Cause.COMPANY_CANCELLED, now).orElse(null);
        audit.record(admin, "BOOKING_CANCELLED_BY_COMPANY", "booking", bookingId, Map.of("reason", reason.trim(),
                "held", recovery == null ? "0" : recovery.amount().toPlainString()));
        return new CompanyCancellation(saved[0], recovery);
    }

    /** The newest recovery of a booking, open or settled. */
    public Optional<Recovery> latest(String bookingId) {
        List<Recovery> all = store.recoveriesOf(bookingId);
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(all.size() - 1));
    }

    /** When the customer must choose by; then it is refunded. */
    public Instant chooseBy(Recovery recovery) {
        return recovery.createdAt().plus(changeRules.choiceWindow());
    }

    /** The Money bonus for choosing credits. Whole rupees, rounded down. */
    public BigDecimal bonusFor(Recovery recovery) {
        return recovery.amount().multiply(BigDecimal.valueOf(changeRules.creditBonusPercent()))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN).setScale(2);
    }

    /** The times the visits can be booked again: someone who could do all of them is free. */
    public Times times(String bookingId) {
        Instant now = clock.instant();
        Recovery recovery = openOne(bookingId);
        Booking booking = find(bookingId);
        List<BookingOccurrence> held = held(booking, recovery);
        RuleSet current = rules.current();
        List<CartService.DayView> days = ChangeTimes.days(current.slots(), now, zone, held.get(0).slot().duration(),
                slot -> who(booking, shifted(held, slot.start()), now).isEmpty() ? Optional.empty() : Optional.of(""));
        return new Times(days, Words.say("changes.recovery.samePriceAsBefore"));
    }

    /**
     * The customer's choice. NEW_TIME needs {@code start}: the visits are booked again from then (a week apart when
     * there were several) with whoever is free, paid with the money already paid (through their Money, so the money
     * trail stays whole). REFUND sends it all back; CREDITS puts it in Money with the bonus.
     */
    public Recovery choose(String bookingId, Recovery.Choice choice, Instant start) {
        if (choice == null) {
            throw ValidationException.field("choice", Words.say("changes.recovery.chooseNewTimeRefund"));
        }
        Recovery first = latest(bookingId).orElseThrow(RecoveryService::nothingToChoose);
        return locks.withLock("recovery:" + first.id(), () -> {
            Recovery recovery = store.recovery(first.id()).orElseThrow();
            if (!recovery.isOpen()) {
                if (recovery.choice() == choice) {
                    return recovery;
                }
                throw new InvalidStateTransitionException(Words.say("changes.recovery.youAlreadyChoseThis"), "RECOVERY_SETTLED");
            }
            Instant now = clock.instant();
            Booking booking = find(bookingId);
            List<BookingOccurrence> held = held(booking, recovery);
            Recovery settled = switch (choice) {
                case REFUND -> {
                    held.forEach(o -> refunds.refund(o, FULL_REFUND, now, RefundDestination.ORIGINAL,
                            booking.customerId()));
                    yield recovery.settle(choice, now, null, null);
                }
                case CREDITS -> {
                    held.forEach(o -> refunds.refund(o, FULL_REFUND, now, RefundDestination.BALANCE,
                            booking.customerId()));
                    BigDecimal bonus = bonusFor(recovery);
                    if (bonus.signum() > 0) {
                        int days = rules.current().wallet().bonusExpiryDays();
                        ledger.record(booking.customerId(), List.of(LedgerEntry.credit(booking.customerId(),
                                Bucket.BONUS, EntryType.GOODWILL, bonus, "goodwill:" + recovery.id(),
                                Words.say("changes.recovery.visitWeCouldnMake"), now, now.plus(Duration.ofDays(days)))));
                    }
                    yield recovery.settle(choice, now, null, bonus);
                }
                case NEW_TIME -> recovery.settle(choice, now, rebook(booking, recovery, held, start, now).id(), null);
            };
            store.save(settled);
            audit.record(null, "RECOVERY_CHOSEN", "booking", bookingId, Map.of("choice", choice.name(),
                    "amount", recovery.amount().toPlainString()));
            notify.accept(booking);
            return settled;
        });
    }

    /** Refunds every recovery not chosen in time. Run on a timer; one failing doesn't stop the rest. */
    public List<Recovery> settleOverdue() {
        Instant now = clock.instant();
        List<Recovery> settled = new ArrayList<>();
        for (Recovery recovery : store.openRecoveries()) {
            if (!chooseBy(recovery).isAfter(now)) {
                try {
                    settled.add(choose(recovery.bookingId(), Recovery.Choice.REFUND, null));
                } catch (RuntimeException e) {
                    // left open; the next round tries again
                }
            }
        }
        return settled;
    }

    private Optional<Recovery> open(Booking booking, List<BookingOccurrence> visits, Recovery.Cause cause,
                                    Instant now) {
        List<String> paid = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO.setScale(2);
        for (BookingOccurrence visit : visits) {
            if (visit.status() != OccurrenceStatus.CONFIRMED) {
                continue;
            }
            Optional<PaymentRecord> payment = payments.findSucceededByOccurrenceId(visit.id());
            if (payment.isPresent()) {
                paid.add(visit.id());
                amount = amount.add(payment.get().amount());
            }
        }
        if (paid.isEmpty()) {
            return Optional.empty();
        }
        Recovery recovery = store.save(new Recovery(UUID.randomUUID().toString(), booking.id(), booking.customerId(),
                cause, paid, amount, now, null, null, null, null));
        audit.record(null, "RECOVERY_OFFERED", "booking", booking.id(), Map.of("cause", cause.name(),
                "amount", amount.toPlainString()));
        notify.accept(booking);
        return Optional.of(recovery);
    }

    private Booking rebook(Booking booking, Recovery recovery, List<BookingOccurrence> held, Instant start,
                           Instant now) {
        if (start == null) {
            throw ValidationException.field("start", Words.say("changes.recovery.pickNewTime"));
        }
        RuleSet current = rules.current();
        Duration length = held.get(0).slot().duration();
        Instant last = now.atZone(zone).toLocalDate().plusDays(current.slots().daysAhead()).atStartOfDay(zone)
                .toInstant();
        if (start.isBefore(now.plus(current.slots().minLead())) || !start.isBefore(last)
                || !ChangeTimes.onGrid(current.slots(), start, zone, length)) {
            throw ValidationException.field("start", Words.say("changes.recovery.thatTimeIsnOffer"));
        }
        List<BookingOccurrence> visits = shifted(held, start);
        List<Maid> candidates = who(booking, visits, now);
        if (candidates.isEmpty()) {
            throw new ConflictException(Words.say("changes.recovery.nobodyFreeThenPick"), "NO_PROFESSIONAL");
        }
        List<BookingTask> tasks = booking.tasks().isEmpty()
                ? List.of(new BookingTask(booking.service().name().toLowerCase(Locale.ROOT),
                        booking.service().name().charAt(0) + booking.service().name().substring(1)
                                .toLowerCase(Locale.ROOT), (int) length.toMinutes(), booking.service()))
                : booking.tasks();
        BookingService.CartPlan plan = new BookingService.CartPlan(candidates,
                visits.size() > 1 ? BookingType.RECURRING : BookingType.SCHEDULED, visits, visits.get(0).slot(),
                tasks, booking.isBoosted(), booking.ruleVersion(), booking.customerId(), booking.customer(),
                Words.say("changes.recovery.nobodyFreeThenPick"));
        Booking rebooked = bookingService.bookCart(() -> plan, "recovery|" + recovery.id() + "|" + start,
                new IdempotencyKey("recovery-" + recovery.id() + "-" + start)).value();
        held.forEach(o -> refunds.refund(o, FULL_REFUND, now, RefundDestination.BALANCE, booking.customerId()));
        PaymentOutcome paid = paymentService.pay(new PayCommand(rebooked.id(), null, PaymentMethod.BALANCE, Map.of(),
                new IdempotencyKey("recovery-pay-" + recovery.id())));
        if (paid.payment().status() == PaymentStatus.FAILED) {
            throw new ConflictException(Words.say("changes.recovery.payFailed",
                    "reason", paid.payment().failureReason()), "PAYMENT_DECLINED");
        }
        audit.record(null, "BOOKING_REBOOKED", "booking", rebooked.id(), Map.of("from", booking.id(),
                "maidId", rebooked.maidId()));
        return rebooked;
    }

    /** The held visits as they were paid: CONFIRMED copies, so their payments can be refunded. */
    private List<BookingOccurrence> held(Booking booking, Recovery recovery) {
        return recovery.occurrenceIds().stream().map(booking::occurrence)
                .map(o -> new BookingOccurrence(o.id(), o.slot(), o.price(), OccurrenceStatus.CONFIRMED,
                        o.visitStatus(), o.startedAt(), o.completedAt(), o.surcharge(), o.tip(), o.boost(),
                        o.discount()))
                .sorted(Comparator.comparing(o -> o.slot().start()))
                .toList();
    }

    /** The held visits again from {@code start}, each as far after the first as before, at the price paid. */
    private static List<BookingOccurrence> shifted(List<BookingOccurrence> held, Instant start) {
        Duration shift = Duration.between(held.get(0).slot().start(), start);
        return held.stream().map(o -> BookingOccurrence.pending(TimeSlot.of(o.slot().start().plus(shift),
                o.slot().end().plus(shift)), o.price(), o.surcharge(), o.tip(), o.boost(), o.discount())).toList();
    }

    /** Who could do all of {@code visits}, best first; never someone it was taken from. */
    private List<Maid> who(Booking booking, List<BookingOccurrence> visits, Instant now) {
        Booking again = new Booking(booking.id(), booking.maidId(), booking.customerId(), booking.type(),
                booking.service(), booking.createdAt(), null, booking.customer(), visits, PartnerDecision.PENDING,
                booking.startCode(), booking.ruleVersion(), booking.tasks(), booking.dispatch());
        return dispatcher.candidates(again, now);
    }

    private Recovery openOne(String bookingId) {
        return latest(bookingId).filter(Recovery::isOpen)
                .orElseThrow(RecoveryService::nothingToChoose);
    }

    private static NotFoundException nothingToChoose() {
        return NotFoundException.withCode(Words.say("changes.recovery.thereNothingChooseThis"), "NO_CHOICE");
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }
}
