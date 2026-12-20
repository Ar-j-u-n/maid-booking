package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * More time during a visit under way. The customer picks 30 or 60 more minutes (as the rules allow) and pays when
 * asking; the professional accepts in the partner app, and the visit's end and price move and the extra counts in
 * their payout like the rest of the visit. Declined, unanswered within {@link BookingChangeRules#extensionAnswer()},
 * or the visit finished first: the payment goes back in full. One request at a time per visit.
 *
 * <p>Only offered when the professional has nothing booked in the extra time. Answering runs under the
 * professional's lock and checks that again, so a booking made meanwhile wins and the request is refunded.
 */
public final class ExtensionService {

    /** One length the customer can add, with its price (GST included). */
    public record Option(int minutes, BigDecimal amount, String label) {
    }

    /** What the customer can ask for now; {@code reason} says why not when nothing is on offer. */
    public record Offer(String occurrenceId, boolean allowed, String reason, List<Option> options) {
    }

    public record Command(String bookingId, String occurrenceId, int minutes, PaymentMethod method,
                          Map<String, String> details) {
    }

    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final AvailabilityService availability;
    private final RuleBook rules;
    private final MaidLockManager locks;
    private final BookingChangeStore store;
    private final PaymentMoves moves;
    private final IdempotencyStore<String> idempotency;
    private final AuditTrail audit;
    private final BookingChangeRules changeRules;
    private final Consumer<Booking> notify;
    private final Clock clock;

    ExtensionService(BookingRepository bookings, MaidRepository maids, AvailabilityService availability, RuleBook rules,
                     MaidLockManager locks, BookingChangeStore store, PaymentMoves moves,
                     IdempotencyStore<String> idempotency, AuditTrail audit, BookingChangeRules changeRules,
                     Consumer<Booking> notify, Clock clock) {
        this.bookings = bookings;
        this.maids = maids;
        this.availability = availability;
        this.rules = rules;
        this.locks = locks;
        this.store = store;
        this.moves = moves;
        this.idempotency = idempotency;
        this.audit = audit;
        this.changeRules = changeRules;
        this.notify = notify;
        this.clock = clock;
    }

    /** What the customer can add to {@code occurrence} at {@code now}. */
    public Offer offer(Booking booking, BookingOccurrence occurrence, Instant now) {
        String reason = null;
        List<Option> options = new ArrayList<>();
        if (booking.partnerDecision() != PartnerDecision.ACCEPTED
                || occurrence.visitStatus() != VisitStatus.IN_PROGRESS || !occurrence.isActive()) {
            reason = Words.say("changes.extension.youCanAddTime");
        } else if (pending(booking.id(), occurrence.id()).isPresent()) {
            reason = Words.say("changes.extension.waitingYourProfessionalAnswer");
        } else {
            int used = extraMinutes(booking.id(), occurrence.id());
            Maid maid = maids.findById(booking.maidId()).orElse(null);
            for (int minutes : changeRules.extensionMinutes()) {
                if (used + minutes <= changeRules.maxExtraMinutes() && maid != null
                        && freeAfter(maid, occurrence, minutes)) {
                    BigDecimal amount = amount(booking, minutes);
                    options.add(new Option(minutes, amount, Labels.minutes(minutes) + " more, "
                            + Labels.rupees(amount)));
                }
            }
            if (options.isEmpty()) {
                reason = used >= changeRules.maxExtraMinutes() ? Words.say("changes.extension.thisVisitCanMade")
                        : Words.say("changes.extension.yourProfessionalHasAnother");
            }
        }
        return new Offer(occurrence.id(), reason == null, reason, options);
    }

    /** The newest request for this visit, if any. */
    public Optional<Extension> latest(String bookingId, String occurrenceId) {
        List<Extension> all = store.extensionsOf(bookingId).stream()
                .filter(e -> e.occurrenceId().equals(occurrenceId)).toList();
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(all.size() - 1));
    }

    /**
     * The customer asks for more time and pays for it now (409 EXTENSION_UNAVAILABLE with the reason, EXTENSION_PENDING,
     * PAYMENT_DECLINED). With the same key, a repeat returns the first request without charging again.
     */
    public Idempotent<Extension> request(Command command, IdempotencyKey key) {
        Objects.requireNonNull(key, "key");
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint(command), "extension",
                () -> ask(command, key).id());
        return new Idempotent<>(find(outcome.value()), outcome.replayed());
    }

    /** The professional says yes: the visit is longer and costs the extra (EXTENSION_LAPSED if too late). */
    public Extension accept(String bookingId, String extensionId) {
        return answer(bookingId, extensionId, Extension.Status.ACCEPTED);
    }

    /** The professional says no: the customer gets the extra back in full. */
    public Extension decline(String bookingId, String extensionId) {
        return answer(bookingId, extensionId, Extension.Status.DECLINED);
    }

    /** Lapses (and refunds) every request not answered in time, or whose visit isn't under way any more. */
    public List<Extension> lapseStale() {
        Instant now = clock.instant();
        List<Extension> lapsed = new ArrayList<>();
        for (Extension pending : store.pendingExtensions()) {
            Booking booking = bookings.findById(pending.bookingId()).orElse(null);
            if (booking == null || stale(pending, booking, now)) {
                lapsed.add(locks.withLock(pending.maidId(), () -> lapse(pending.id(), now)));
            }
        }
        return lapsed;
    }

    private Extension ask(Command command, IdempotencyKey key) {
        Instant now = clock.instant();
        if (command.method() == null) {
            throw ValidationException.field("method", Words.say("changes.extension.chooseHowPay"));
        }
        Booking booking = booking(command.bookingId());
        BookingOccurrence occurrence = booking.occurrence(command.occurrenceId());
        Offer offer = offer(booking, occurrence, now);
        Option option = offer.options().stream().filter(o -> o.minutes() == command.minutes()).findFirst()
                .orElseThrow(() -> offer.allowed()
                        ? ValidationException.field("minutes", Words.say("changes.extension.chooseOneLengthsOffer"))
                        : new ConflictException(offer.reason(), "EXTENSION_UNAVAILABLE"));
        PaymentRecord payment = moves.charge(booking.id(), occurrence.id(), booking.customerId(), command.method(),
                command.details(), option.amount(), key, now);
        Extension extension = locks.withLock(booking.maidId(), () -> {
            if (pending(booking.id(), occurrence.id()).isPresent()) {
                return null;
            }
            return store.save(new Extension(UUID.randomUUID().toString(), booking.id(), occurrence.id(),
                    booking.maidId(), option.minutes(), option.amount(), payment.id(), Extension.Status.PENDING, now,
                    null));
        });
        if (extension == null) {
            moves.refundToOrigin(payment, now);
            throw new ConflictException(Words.say("changes.extension.waitingYourProfessionalAnswer"), "EXTENSION_PENDING");
        }
        audit.record(null, "EXTENSION_REQUESTED", "booking", booking.id(), Map.of("occurrenceId", occurrence.id(),
                "minutes", String.valueOf(option.minutes()), "amount", option.amount().toPlainString()));
        notify.accept(booking);
        return extension;
    }

    private Extension answer(String bookingId, String extensionId, Extension.Status answer) {
        Extension extension = find(extensionId);
        if (!extension.bookingId().equals(bookingId)) {
            throw new NotFoundException("Extension", extensionId);
        }
        Instant now = clock.instant();
        Extension answered = locks.withLock(extension.maidId(), () -> {
            Extension current = find(extensionId);
            if (current.status() == answer) {
                return current;
            }
            if (!current.isPending()) {
                throw new InvalidStateTransitionException("This request for more time was already "
                        + current.status().name().toLowerCase(java.util.Locale.ROOT), "EXTENSION_ANSWERED");
            }
            Booking booking = booking(bookingId);
            if (answer == Extension.Status.ACCEPTED) {
                BookingOccurrence occurrence = booking.occurrence(current.occurrenceId());
                Maid maid = maids.findById(booking.maidId()).orElse(null);
                if (stale(current, booking, now) || maid == null || !booking.maidId().equals(current.maidId())
                        || !freeAfter(maid, occurrence, current.minutes())) {
                    lapse(current.id(), now);
                    return null;
                }
                bookings.save(booking.extendVisit(occurrence.id(), Duration.ofMinutes(current.minutes()),
                        current.amount()));
                return store.save(current.answer(Extension.Status.ACCEPTED, now));
            }
            moves.refundToOrigin(current.paymentId(), now);
            Extension declined = store.save(current.answer(Extension.Status.DECLINED, now));
            notify.accept(booking);
            return declined;
        });
        if (answered == null) {
            throw new ConflictException("It's too late to add this time now. The customer has been refunded.",
                    "EXTENSION_LAPSED");
        }
        audit.record(null, "EXTENSION_" + answered.status().name(), "booking", bookingId,
                Map.of("extensionId", extensionId));
        return answered;
    }

    /** Under the professional's lock: refunds and closes a pending request. */
    private Extension lapse(String extensionId, Instant now) {
        Extension current = find(extensionId);
        if (!current.isPending()) {
            return current;
        }
        moves.refundToOrigin(current.paymentId(), now);
        Extension lapsed = store.save(current.answer(Extension.Status.LAPSED, now));
        bookings.findById(current.bookingId()).ifPresent(notify);
        return lapsed;
    }

    private boolean stale(Extension extension, Booking booking, Instant now) {
        BookingOccurrence occurrence = booking.occurrences().stream()
                .filter(o -> o.id().equals(extension.occurrenceId())).findFirst().orElse(null);
        return occurrence == null || occurrence.visitStatus() != VisitStatus.IN_PROGRESS || !occurrence.isActive()
                || !extension.requestedAt().plus(changeRules.extensionAnswer()).isAfter(now);
    }

    /** Nothing else booked in the {@code minutes} after the visit's end. Their hours are theirs to judge. */
    private boolean freeAfter(Maid maid, BookingOccurrence occurrence, int minutes) {
        TimeSlot extra = TimeSlot.of(occurrence.slot().end(), occurrence.slot().end().plus(Duration.ofMinutes(minutes)));
        return availability.busySlots(maid, extra).stream().filter(busy -> !busy.equals(occurrence.slot()))
                .noneMatch(extra::overlaps);
    }

    private int extraMinutes(String bookingId, String occurrenceId) {
        return store.extensionsOf(bookingId).stream()
                .filter(e -> e.occurrenceId().equals(occurrenceId) && e.status() == Extension.Status.ACCEPTED)
                .mapToInt(Extension::minutes).sum();
    }

    private Optional<Extension> pending(String bookingId, String occurrenceId) {
        return store.extensionsOf(bookingId).stream()
                .filter(e -> e.occurrenceId().equals(occurrenceId) && e.isPending()).findFirst();
    }

    /** The extra time's price: the rate per half hour, plus GST under the booking's own rules. */
    BigDecimal amount(Booking booking, int minutes) {
        BigDecimal base = changeRules.extensionPricePerHalfHour().multiply(BigDecimal.valueOf(minutes / 30))
                .setScale(2, RoundingMode.HALF_UP);
        return base.add(rules.forBooking(booking).pricing().gstOn(base));
    }

    private Booking booking(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId))
                .expireLapsedHolds(clock.instant());
    }

    private Extension find(String extensionId) {
        return store.extension(extensionId).orElseThrow(() -> new NotFoundException("Extension", extensionId));
    }

    private static String fingerprint(Command command) {
        Map<String, String> details = new TreeMap<>(command.details() == null ? Map.of() : command.details());
        return command.bookingId() + "|" + command.occurrenceId() + "|" + command.minutes() + "|" + command.method()
                + "|" + details;
    }
}
