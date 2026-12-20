package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One concrete visit: a slot, its price (fixed at booking time), its payment-driven status and its visit
 * status (whether the professional has started and finished it). Immutable.
 *
 * @param price       what the customer pays for this visit: the visit, any busy-time surcharge and any tip
 * @param startedAt   when the visit started (null until IN_PROGRESS)
 * @param completedAt when it was completed (null until COMPLETED)
 * @param surcharge   the busy-time part of {@code price} (0 if none)
 * @param tip         the tip in {@code price}: all of it goes to the professional (0 if none)
 * @param boost       the boost in {@code price}, paid so that professionals outside their usual hours are asked
 *                    too: like the tip, all of it goes to the professional and it is never commissioned (0 if none)
 * @param discount    what a coupon or a Pass took off {@code price} (already taken off it); null if none
 */
public record BookingOccurrence(String id, TimeSlot slot, BigDecimal price, OccurrenceStatus status,
                                VisitStatus visitStatus, Instant startedAt, Instant completedAt,
                                BigDecimal surcharge, BigDecimal tip, BigDecimal boost, Discount discount) {

    /** A visit can start this long before its slot does, or any time earlier once the professional is at the door. */
    public static final Duration EARLY_START = Duration.ofMinutes(15);

    public BookingOccurrence {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(status, "status");
        visitStatus = visitStatus == null ? VisitStatus.SCHEDULED : visitStatus;
        surcharge = surcharge == null ? BigDecimal.ZERO.setScale(2) : surcharge;
        tip = tip == null ? BigDecimal.ZERO.setScale(2) : tip;
        boost = boost == null ? BigDecimal.ZERO.setScale(2) : boost;
    }

    public BookingOccurrence(String id, TimeSlot slot, BigDecimal price, OccurrenceStatus status,
                             VisitStatus visitStatus, Instant startedAt, Instant completedAt,
                             BigDecimal surcharge, BigDecimal tip, BigDecimal boost) {
        this(id, slot, price, status, visitStatus, startedAt, completedAt, surcharge, tip, boost, null);
    }

    public BookingOccurrence(String id, TimeSlot slot, BigDecimal price, OccurrenceStatus status,
                             VisitStatus visitStatus, Instant startedAt, Instant completedAt,
                             BigDecimal surcharge, BigDecimal tip) {
        this(id, slot, price, status, visitStatus, startedAt, completedAt, surcharge, tip, null);
    }

    public BookingOccurrence(String id, TimeSlot slot, BigDecimal price, OccurrenceStatus status,
                             VisitStatus visitStatus, Instant startedAt, Instant completedAt) {
        this(id, slot, price, status, visitStatus, startedAt, completedAt, null, null);
    }

    /** A visit that has not started. */
    public BookingOccurrence(String id, TimeSlot slot, BigDecimal price, OccurrenceStatus status) {
        this(id, slot, price, status, VisitStatus.SCHEDULED, null, null);
    }

    public static BookingOccurrence pending(TimeSlot slot, BigDecimal price) {
        return new BookingOccurrence(UUID.randomUUID().toString(), slot, price, OccurrenceStatus.PENDING_PAYMENT);
    }

    /** An unpaid visit priced by the rules: {@code price} is the total, surcharge and tip included. */
    public static BookingOccurrence pending(TimeSlot slot, BigDecimal price, BigDecimal surcharge, BigDecimal tip) {
        return pending(slot, price, surcharge, tip, null);
    }

    /** As above, with a {@code boost} in the price too. */
    public static BookingOccurrence pending(TimeSlot slot, BigDecimal price, BigDecimal surcharge, BigDecimal tip,
                                            BigDecimal boost) {
        return pending(slot, price, surcharge, tip, boost, null);
    }

    /** As above, with a {@code discount} already taken off the price. */
    public static BookingOccurrence pending(TimeSlot slot, BigDecimal price, BigDecimal surcharge, BigDecimal tip,
                                            BigDecimal boost, Discount discount) {
        return new BookingOccurrence(UUID.randomUUID().toString(), slot, price, OccurrenceStatus.PENDING_PAYMENT,
                VisitStatus.SCHEDULED, null, null, surcharge, tip, boost, discount);
    }

    /** The tip and the boost: the professional's in full, never commissioned, and refunded in full on a cancel. */
    public BigDecimal uncommissioned() {
        return tip.add(boost);
    }

    /**
     * What the platform pays the professional on top of what the customer paid: the discount, while the visit
     * is still on (a cancelled visit earns only from what the customer paid).
     */
    public BigDecimal coveredByPlatform() {
        return discount == null || status != OccurrenceStatus.CONFIRMED ? BigDecimal.ZERO.setScale(2)
                : discount.amount();
    }

    public boolean isBoosted() {
        return boost.signum() > 0;
    }

    public BookingOccurrence confirm() {
        return moveTo(OccurrenceStatus.CONFIRMED);
    }

    /** Refused once the professional has started the visit (ALREADY_STARTED). */
    public BookingOccurrence cancel() {
        if (visitStatus != VisitStatus.SCHEDULED) {
            throw new InvalidStateTransitionException("Occurrence " + id + " is " + visitStatus
                    + " and can no longer be cancelled", "ALREADY_STARTED");
        }
        return moveTo(OccurrenceStatus.CANCELLED);
    }

    public BookingOccurrence expire() {
        return moveTo(OccurrenceStatus.EXPIRED);
    }

    /**
     * Starts a paid visit, from {@link #EARLY_START} before the slot until the slot ends; when the professional
     * has said they're at the door ({@code arrived}), as early as they like, since the customer giving them the code
     * agrees to it. The slot stays as booked. Starting a visit that is already under way or done changes nothing.
     * Codes: ALREADY_CANCELLED, NOT_PAID, TOO_EARLY, ALREADY_ENDED.
     */
    public BookingOccurrence start(Instant now, boolean arrived) {
        if (visitStatus != VisitStatus.SCHEDULED) {
            return this;
        }
        requirePaid();
        if (!arrived && now.isBefore(slot.start().minus(EARLY_START))) {
            throw new ConflictException("Visit " + id + " can start from " + slot.start().minus(EARLY_START),
                    "TOO_EARLY");
        }
        if (hasEndedBy(now)) {
            throw new InvalidStateTransitionException("Visit " + id + " ended at " + slot.end(), "ALREADY_ENDED");
        }
        return new BookingOccurrence(id, slot, price, status, VisitStatus.IN_PROGRESS, now, null, surcharge, tip, boost, discount);
    }

    /** Completes a visit under way; completing it again changes nothing. Not started yet: NOT_STARTED. */
    public BookingOccurrence complete(Instant now) {
        return switch (visitStatus) {
            case COMPLETED -> this;
            case SCHEDULED -> throw new InvalidStateTransitionException(
                    "Visit " + id + " has not been started", "NOT_STARTED");
            case IN_PROGRESS -> new BookingOccurrence(id, slot, price, status, VisitStatus.COMPLETED, startedAt, now, surcharge, tip, boost, discount);
        };
    }

    /**
     * The same visit at another time, now costing {@code newPrice} with {@code newSurcharge} as its busy-time part.
     * Only before it has started (VISIT_STARTED) and while it is live (ALREADY_CANCELLED).
     */
    public BookingOccurrence movedTo(TimeSlot newSlot, BigDecimal newPrice, BigDecimal newSurcharge) {
        Objects.requireNonNull(newSlot, "newSlot");
        if (visitStatus != VisitStatus.SCHEDULED) {
            throw new InvalidStateTransitionException("Visit " + id + " has started", "VISIT_STARTED");
        }
        if (!isActive()) {
            throw new InvalidStateTransitionException("Occurrence " + id + " is " + status, "ALREADY_CANCELLED");
        }
        return new BookingOccurrence(id, newSlot, newPrice, status, visitStatus, startedAt, completedAt, newSurcharge,
                tip, boost, discount);
    }

    /** The visit under way, made {@code extra} longer for {@code amount} more (NOT_IN_PROGRESS otherwise). */
    public BookingOccurrence extendedBy(Duration extra, BigDecimal amount) {
        if (visitStatus != VisitStatus.IN_PROGRESS) {
            throw new InvalidStateTransitionException("Visit " + id + " isn't under way", "NOT_IN_PROGRESS");
        }
        return new BookingOccurrence(id, TimeSlot.of(slot.start(), slot.end().plus(extra)), price.add(amount), status,
                visitStatus, startedAt, completedAt, surcharge, tip, boost, discount);
    }

    /** Ready for the professional to start: paid and live. */
    void requirePaid() {
        if (status == OccurrenceStatus.CANCELLED) {
            throw new InvalidStateTransitionException("Occurrence " + id + " is cancelled", "ALREADY_CANCELLED");
        }
        if (status != OccurrenceStatus.CONFIRMED) {
            throw new InvalidStateTransitionException("Occurrence " + id + " is " + status + ", not paid", "NOT_PAID");
        }
    }

    public boolean isActive() {
        return status.holdsSlot();
    }

    /** True once the professional has started it (IN_PROGRESS or COMPLETED). */
    public boolean visitStarted() {
        return visitStatus != VisitStatus.SCHEDULED;
    }

    public boolean hasStartedBy(Instant now) {
        return !slot.start().isAfter(now);
    }

    public boolean hasEndedBy(Instant now) {
        return !slot.end().isAfter(now);
    }

    private BookingOccurrence moveTo(OccurrenceStatus next) {
        if (!status.canMoveTo(next)) {
            throw new InvalidStateTransitionException(
                    "Occurrence " + id + " is " + status + " and cannot become " + next);
        }
        return new BookingOccurrence(id, slot, price, next, visitStatus, startedAt, completedAt, surcharge, tip, boost, discount);
    }
}
