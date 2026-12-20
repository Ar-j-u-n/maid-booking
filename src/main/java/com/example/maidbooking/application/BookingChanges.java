package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Changes to a booking after it is made: moving a visit ({@link RescheduleService}), the professional's way to the
 * door ({@link VisitProgressService}), more time during a visit ({@link ExtensionService}) and the customer's choice
 * after a visit we couldn't serve ({@link RecoveryService}). Builds them from their parts, and puts what each allows
 * now into one view for the apps.
 */
public final class BookingChanges {

    /** What the services need. {@code changed} tells the booking's customer and professional something changed. */
    public record Parts(BookingRepository bookings, MaidRepository maids, PaymentRepository payments,
                        PaymentGateway gateway, PaymentMethodStrategies methods, WalletLedger ledger,
                        AvailabilityService availability, Dispatcher dispatcher, BookingService bookingService,
                        PaymentService paymentService, RuleBook rules, MaidLockManager locks,
                        BookingChangeStore store, IdempotencyStore<String> rescheduleKeys,
                        IdempotencyStore<String> extensionKeys, AuditTrail audit, BookingChangeRules changeRules,
                        Consumer<Booking> changed, Clock clock, ZoneId zone) {
    }

    /** Everything a booking allows now. Parts that don't apply are null; a professional sees no customer choices. */
    public record View(List<ProgressView> progress, RescheduleView reschedule, ExtensionView extension,
                       RecoveryView recovery) {
    }

    /** How far the professional has got to a visit; {@code label} in words for the customer. */
    public record ProgressView(String occurrenceId, VisitProgress.Step step, String label, Instant onTheWayAt,
                               Instant arrivedAt) {
    }

    /** Whether the next visit can be moved, until when, and how often it has been. */
    public record RescheduleView(String occurrenceId, boolean allowed, String reason, Instant deadline, long moved) {
    }

    /** More time for the visit under way: what is on offer, and the newest request. */
    public record ExtensionView(String occurrenceId, boolean allowed, String reason,
                                List<ExtensionService.Option> options, RequestView latest) {
    }

    public record RequestView(String id, int minutes, BigDecimal amount, Extension.Status status, Instant requestedAt,
                              String label) {
    }

    /** The choice after a visit we couldn't serve; {@code chosen} once made. */
    public record RecoveryView(String id, Recovery.Cause cause, String title, String message, BigDecimal amount,
                               Instant chooseBy, List<ChoiceView> choices, Recovery.Choice chosen,
                               String chosenLabel, String newBookingId) {
    }

    public record ChoiceView(Recovery.Choice choice, String title, String detail) {
    }

    private final RescheduleService reschedules;
    private final VisitProgressService progress;
    private final ExtensionService extensions;
    private final RecoveryService recoveries;
    private final BookingRepository bookings;
    private final BookingChangeRules changeRules;
    private final Clock clock;
    private final ZoneId zone;

    public BookingChanges(Parts parts) {
        PaymentMoves moves = new PaymentMoves(parts.payments(), parts.gateway(), parts.methods(), parts.ledger());
        this.reschedules = new RescheduleService(parts.bookings(), parts.maids(), parts.availability(),
                parts.dispatcher(), parts.rules(), parts.locks(), parts.store(), moves, parts.rescheduleKeys(),
                parts.audit(), parts.changeRules(), parts.clock(), parts.zone());
        this.progress = new VisitProgressService(parts.bookings(), parts.store(), parts.locks(), parts.changeRules(),
                parts.changed(), parts.clock(), parts.zone());
        this.extensions = new ExtensionService(parts.bookings(), parts.maids(), parts.availability(), parts.rules(),
                parts.locks(), parts.store(), moves, parts.extensionKeys(), parts.audit(), parts.changeRules(),
                parts.changed(), parts.clock());
        this.recoveries = new RecoveryService(parts.bookings(), parts.payments(),
                new Refunds(parts.payments(), parts.gateway(), parts.ledger()), parts.ledger(), parts.dispatcher(),
                parts.bookingService(), parts.paymentService(), parts.rules(), parts.locks(), parts.store(),
                parts.audit(), parts.changeRules(), parts.changed(), parts.clock(), parts.zone());
        this.bookings = parts.bookings();
        this.changeRules = parts.changeRules();
        this.clock = parts.clock();
        this.zone = parts.zone();
        parts.dispatcher().settleWithdrawalsWith(recoveries::hold);
    }

    public RescheduleService reschedules() {
        return reschedules;
    }

    public VisitProgressService progress() {
        return progress;
    }

    public ExtensionService extensions() {
        return extensions;
    }

    public RecoveryService recoveries() {
        return recoveries;
    }

    public BookingChangeRules rules() {
        return changeRules;
    }

    /** What {@code bookingId} allows now; {@code forCustomer} false leaves out what only the customer decides. */
    public View view(String bookingId, boolean forCustomer) {
        Instant now = clock.instant();
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId))
                .expireLapsedHolds(now);
        List<ProgressView> steps = new ArrayList<>();
        for (BookingOccurrence occurrence : booking.occurrences()) {
            VisitProgress p = progress.of(booking, occurrence);
            if (p.step() != VisitProgress.Step.NONE && occurrence.isActive()
                    && occurrence.visitStatus() == VisitStatus.SCHEDULED) {
                steps.add(new ProgressView(occurrence.id(), p.step(), progressLabel(p), p.onTheWayAt(), p.arrivedAt()));
            }
        }
        BookingOccurrence next = booking.occurrences().stream()
                .filter(o -> o.isActive() && o.visitStatus() == VisitStatus.SCHEDULED && !o.hasEndedBy(now))
                .findFirst().orElse(null);
        RescheduleView reschedule = null;
        if (forCustomer && next != null) {
            RescheduleService.Check check = reschedules.check(booking, next, now);
            reschedule = new RescheduleView(next.id(), check.allowed(), check.reason(), check.deadline(),
                    reschedules.moved(booking, next));
        }
        BookingOccurrence underWay = booking.occurrences().stream()
                .filter(o -> o.isActive() && o.visitStatus() == VisitStatus.IN_PROGRESS).findFirst().orElse(null);
        ExtensionView extension = null;
        if (underWay != null) {
            ExtensionService.Offer offer = extensions.offer(booking, underWay, now);
            RequestView latest = extensions.latest(booking.id(), underWay.id()).map(BookingChanges::requestView)
                    .orElse(null);
            extension = new ExtensionView(underWay.id(), forCustomer && offer.allowed(), offer.reason(),
                    forCustomer ? offer.options() : List.of(), latest);
        }
        RecoveryView recovery = forCustomer ? recoveries.latest(booking.id()).map(this::recoveryView).orElse(null)
                : null;
        return new View(steps, reschedule, extension, recovery);
    }

    private static String progressLabel(VisitProgress p) {
        return p.step() == VisitProgress.Step.ARRIVED ? Words.say("changes.yourProfessionalHasArrived")
                : Words.say("changes.yourProfessionalWay");
    }

    private static RequestView requestView(Extension e) {
        String label = switch (e.status()) {
            case PENDING -> Words.say("changes.extension.pending", "minutes", Labels.minutes(e.minutes()));
            case ACCEPTED -> Words.say("changes.extension.accepted", "minutes", Labels.minutes(e.minutes()));
            case DECLINED -> Words.say("changes.extension.declined", "amount", Labels.rupees(e.amount()));
            case LAPSED -> Words.say("changes.extension.lapsed", "amount", Labels.rupees(e.amount()));
        };
        return new RequestView(e.id(), e.minutes(), e.amount(), e.status(), e.requestedAt(), label);
    }

    private RecoveryView recoveryView(Recovery r) {
        String amount = Labels.rupees(r.amount());
        String title = switch (r.cause()) {
            case PROFESSIONAL_DECLINED, PROFESSIONAL_GAVE_UP -> Words.say("changes.yourProfessionalCanMake");
            case NO_ANSWER -> Words.say("changes.weCouldnFindProfessional");
            case COMPANY_CANCELLED -> Words.say("changes.weHadCancelYour");
        };
        Instant by = recoveries.chooseBy(r);
        var local = by.atZone(zone);
        String deadline = Words.say("booking.display.when",
                "day", Labels.day(local.toLocalDate(), clock.instant().atZone(zone).toLocalDate()),
                "time", Labels.time(local.toLocalTime()));
        String message = Words.say("changes.recovery.message", "amount", amount, "deadline", deadline);
        BigDecimal bonus = recoveries.bonusFor(r);
        List<ChoiceView> choices = List.of(
                new ChoiceView(Recovery.Choice.NEW_TIME, Words.say("changes.newTime.title"), Words.say("changes.samePriceWithWhoever")),
                new ChoiceView(Recovery.Choice.REFUND, Words.say("changes.recovery.refund", "amount", amount), Words.say("changes.backWhereYouPaid")),
                new ChoiceView(Recovery.Choice.CREDITS, bonus.signum() > 0
                        ? Words.say("changes.recovery.credits.bonus", "amount", amount, "bonus", Labels.rupees(bonus))
                        : Words.say("changes.recovery.credits", "amount", amount),
                        Words.say("changes.useAnyBookingAt")));
        String chosen = r.choice() == null ? null : switch (r.choice()) {
            case NEW_TIME -> Words.say("changes.bookedAgainNewTime");
            case REFUND -> Words.say("changes.recovery.refunded", "amount", amount);
            case CREDITS -> r.bonus().signum() > 0
                    ? Words.say("changes.recovery.credited.bonus", "amount", amount, "bonus", Labels.rupees(r.bonus()))
                    : Words.say("changes.recovery.credited", "amount", amount);
        };
        return new RecoveryView(r.id(), r.cause(), title, r.isOpen() ? message : chosen, r.amount(), by,
                r.isOpen() ? choices : List.of(), r.choice(), chosen, r.newBookingId());
    }
}
