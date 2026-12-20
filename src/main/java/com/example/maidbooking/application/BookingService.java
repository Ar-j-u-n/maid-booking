package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.BookingStrategies;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.SlotUnavailableException;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import com.example.maidbooking.domain.rules.RuleSet;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ConflictException;

/**
 * Creates bookings. The type-specific part (which slots?) comes from a BookingStrategy; the rest is the
 * same for every type: check the maid is free for every slot and save, both under the maid's lock.
 * A recurring booking is all-or-nothing: one clash rejects the whole series.
 *
 * <p>A one-off booking holds its slot unpaid for {@code holdDuration}; then the slot is free again and the
 * booking reads as EXPIRED. With an Idempotency-Key, sending the same request again returns the booking
 * the first one created instead of creating (or being refused) a second.
 */
public final class BookingService {

    private final MaidRepository maids;
    private final BookingRepository bookings;
    private final BookingStrategies strategies;
    private final MaidLockManager locks;
    private final Clock clock;
    private final IdempotencyStore<String> idempotency;
    private final Duration holdDuration;
    private final RuleBook rules;

    /** @param rules prices each visit (rate for its length, busy-time surcharge, tip); the booking keeps the version */
    public BookingService(MaidRepository maids, BookingRepository bookings, BookingStrategies strategies,
                          MaidLockManager locks, Clock clock, IdempotencyStore<String> idempotency,
                          Duration holdDuration, RuleBook rules) {
        if (holdDuration == null || holdDuration.isNegative() || holdDuration.isZero()) {
            throw new IllegalArgumentException("holdDuration must be positive");
        }
        this.maids = maids;
        this.bookings = bookings;
        this.strategies = strategies;
        this.locks = locks;
        this.clock = clock;
        this.idempotency = idempotency;
        this.holdDuration = holdDuration;
        this.rules = rules;
    }

    public Booking book(BookingRequest request) {
        return create(request);
    }

    /** Books once per key; {@code key} may be null for a request that needs no replay protection. */
    public Idempotent<Booking> book(BookingRequest request, IdempotencyKey key) {
        if (key == null) {
            return new Idempotent<>(create(request), false);
        }
        Idempotent<String> outcome = Idempotent.run(idempotency, key, Fingerprint.of(request), "booking",
                () -> create(request).id());
        return new Idempotent<>(get(outcome.value()), outcome.replayed());
    }

    /** The booking as it stands now (a lapsed hold reads as EXPIRED). */
    public Booking get(String bookingId) {
        return bookings.findById(bookingId)
                .map(booking -> booking.expireLapsedHolds(clock.instant()))
                .orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    /** Bookings as they stand now, newest first; a null filter matches everything. */
    public List<Booking> list(String customerId, String maidId) {
        Instant now = clock.instant();
        return bookings.findAll().stream()
                .filter(b -> customerId == null || b.customerId().equals(customerId))
                .filter(b -> maidId == null || b.maidId().equals(maidId))
                .map(b -> b.expireLapsedHolds(now))
                .sorted(Comparator.comparing(Booking::createdAt).reversed().thenComparing(Booking::id))
                .toList();
    }

    /**
     * A cart booking ready to place.
     *
     * @param candidates who may take it, best first: each is tried in turn under their lock
     * @param slot       the visit
     * @param mustBeFree what the professional must have free (the visit, and for Instant the trip there)
     * @param total      the whole price (items, fee, GST, any surcharge, the tip and any boost)
     * @param boost      0, or the boost the customer agreed to: then someone open to boosts may take it outside
     *                   their working hours
     */
    /**
     * A priced cart, ready to place: the {@code visits} (one, or one a week), the professionals to try in order,
     * and from when the first must be free ({@code mustBeFree}: for Instant, from now until the visit ends).
     * {@code boosted}: the price includes a boost, so a professional outside their usual hours may take it.
     */
    public record CartPlan(List<Maid> candidates, BookingType type, List<BookingOccurrence> visits,
                           TimeSlot mustBeFree, List<BookingTask> tasks, boolean boosted, int ruleVersion,
                           String customerId, CustomerDetails customer, String noneFree) {
    }

    /**
     * Books a cart with the first candidate who is free for {@code mustBeFree} and works then; 409
     * NO_PROFESSIONAL when nobody is. The plan is only worked out for a new request: a repeat of the same
     * request with the same Idempotency-Key ({@code fingerprint} equal) returns the first booking.
     */
    public Idempotent<Booking> bookCart(Supplier<CartPlan> plan, String fingerprint, IdempotencyKey key) {
        return bookCart(null, plan, fingerprint, key);
    }

    /**
     * As {@link #bookCart(Supplier, String, IdempotencyKey)}, for {@code customerId} under their checkout lock
     * ({@link CustomerLocks}): the plan checks what coupons and Pass visits they have used, and the booking that
     * uses one is saved before another checkout of theirs can check.
     */
    public Idempotent<Booking> bookCart(String customerId, Supplier<CartPlan> plan, String fingerprint,
                                        IdempotencyKey key) {
        if (customerId != null) {
            return locks.withLock(CustomerLocks.checkout(customerId), () -> bookCartNow(plan, fingerprint, key));
        }
        return bookCartNow(plan, fingerprint, key);
    }

    private Idempotent<Booking> bookCartNow(Supplier<CartPlan> plan, String fingerprint, IdempotencyKey key) {
        if (key == null) {
            return new Idempotent<>(placeCart(plan.get()), false);
        }
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint, "booking",
                () -> placeCart(plan.get()).id());
        return new Idempotent<>(get(outcome.value()), outcome.replayed());
    }

    private Booking placeCart(CartPlan plan) {
        Instant now = clock.instant();
        Skill service = plan.tasks().get(0).skill();
        for (Maid candidate : plan.candidates()) {
            Optional<Booking> booked = locks.withLock(candidate.id(), () -> {
                Maid maid = maids.findById(candidate.id()).filter(Maid::isListed).orElse(null);
                if (maid == null || !canTake(maid, plan, now)) {
                    return Optional.empty();
                }
                // Every visit, weekly ones too, is paid at checkout, so all of them share the usual hold.
                Booking booking = Booking.forCart(maid.id(), plan.customerId(), plan.type(), service, plan.visits(),
                        plan.tasks(), plan.ruleVersion(), now, now.plus(holdDuration), plan.customer());
                return Optional.of(bookings.save(booking));
            });
            if (booked.isPresent()) {
                return booked.get();
            }
        }
        throw new ConflictException(plan.noneFree(), "NO_PROFESSIONAL");
    }

    /** Under the maid's lock: they have every skill, work at every visit, and are free for all of them. */
    private boolean canTake(Maid maid, CartPlan plan, Instant now) {
        if (plan.tasks().stream().anyMatch(t -> t.skill() != null && !maid.offers(t.skill()))) {
            return false;
        }
        for (int i = 0; i < plan.visits().size(); i++) {
            TimeSlot slot = plan.visits().get(i).slot();
            TimeSlot mustBeFree = i == 0 ? plan.mustBeFree() : slot;
            if (!maid.worksAt(slot, plan.boosted()) || !bookings.findActiveSlots(maid.id(), mustBeFree, now).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private Booking create(BookingRequest request) {
        Maid maid = maids.findById(request.maidId())
                .filter(Maid::isListed)
                .orElseThrow(() -> new NotFoundException("Maid", request.maidId()));
        if (!maid.offers(request.service())) {
            throw new ValidationException(Words.say("booking.doesNotOffer", "name", maid.name(), "service", request.service()));
        }
        Instant now = clock.instant();
        RuleSet current = rules.current();
        BigDecimal tip = current.pricing().checkTip(request.tip());
        List<TimeSlot> slots = strategies.forType(request.type()).plan(request, maid.zone(), now);
        return locks.withLock(maid.id(), () -> reserve(maid, request, slots, current, tip, now));
    }

    /** Must run under the maid's lock: the read of busy slots and the save form one critical section. */
    private Booking reserve(Maid maid, BookingRequest request, List<TimeSlot> slots, RuleSet current, BigDecimal tip,
                            Instant now) {
        TimeSlot span = TimeSlot.of(
                slots.stream().map(TimeSlot::start).min(Comparator.naturalOrder()).orElseThrow(),
                slots.stream().map(TimeSlot::end).max(Comparator.naturalOrder()).orElseThrow());
        List<TimeSlot> busy = bookings.findActiveSlots(maid.id(), span, now);
        List<TimeSlot> unavailable = slots.stream().filter(slot -> !maid.isAvailableFor(slot, busy)).toList();
        if (!unavailable.isEmpty()) {
            throw new SlotUnavailableException(maid.id(), maid.name(), unavailable);
        }
        Instant holdExpiresAt = request.type() == BookingType.RECURRING ? null : now.plus(holdDuration);
        Booking booking = Booking.create(maid.id(), request.customerId(), request.type(), request.service(),
                slots, maid, current, tip, now, holdExpiresAt, request.customer());
        return bookings.save(booking);
    }
}
