package com.example.maidbooking.domain.change;

import java.time.Instant;
import java.util.Objects;

/**
 * How far the professional has got to a visit before starting it with the customer's code:
 * <pre>
 *   (nothing) --on my way--> ON_THE_WAY --I've arrived--> ARRIVED
 * </pre>
 * Kept apart from the booking: it changes nothing about money or the slot. Tapping a step again changes nothing;
 * "I've arrived" without "On my way" first counts as both.
 */
public record VisitProgress(String occurrenceId, String bookingId, String maidId, Instant onTheWayAt,
                            Instant arrivedAt) {

    public enum Step { NONE, ON_THE_WAY, ARRIVED }

    public VisitProgress {
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(maidId, "maidId");
    }

    public static VisitProgress none(String occurrenceId, String bookingId, String maidId) {
        return new VisitProgress(occurrenceId, bookingId, maidId, null, null);
    }

    public Step step() {
        return arrivedAt != null ? Step.ARRIVED : onTheWayAt != null ? Step.ON_THE_WAY : Step.NONE;
    }

    public VisitProgress onTheWay(Instant now) {
        return onTheWayAt != null ? this : new VisitProgress(occurrenceId, bookingId, maidId, now, arrivedAt);
    }

    public VisitProgress arrived(Instant now) {
        if (arrivedAt != null) {
            return this;
        }
        return new VisitProgress(occurrenceId, bookingId, maidId, onTheWayAt == null ? now : onTheWayAt, now);
    }

    /** The booking was handed to someone else: their progress starts afresh. */
    public boolean belongsTo(String currentMaidId) {
        return maidId.equals(currentMaidId);
    }
}
