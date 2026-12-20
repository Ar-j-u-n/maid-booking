package com.example.maidbooking.domain.maid;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.Instant;

/**
 * A half-open interval {@code [start, end)}. Two slots that only touch (one ends exactly when the next
 * starts) do not overlap, so back-to-back bookings are allowed.
 */
public record TimeSlot(Instant start, Instant end) {

    public TimeSlot {
        if (start == null || end == null) {
            throw new ValidationException("A time slot needs both a start and an end");
        }
        if (!end.isAfter(start)) {
            throw new ValidationException("End (" + end + ") must be after start (" + start + ")");
        }
    }

    public static TimeSlot of(Instant start, Instant end) {
        return new TimeSlot(start, end);
    }

    public static TimeSlot starting(Instant start, Duration length) {
        if (length == null || length.isZero() || length.isNegative()) {
            throw new ValidationException("Duration must be positive");
        }
        return new TimeSlot(start, start.plus(length));
    }

    /** {@code [a,b)} and {@code [c,d)} overlap iff {@code a < d && c < b}. */
    public boolean overlaps(TimeSlot other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }

    /** True when {@code other} lies completely inside this slot. */
    public boolean contains(TimeSlot other) {
        return !other.start.isBefore(start) && !other.end.isAfter(end);
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    @Override
    public String toString() {
        return "[" + start + ", " + end + ")";
    }
}
