package com.example.maidbooking.domain.change;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * One move of a visit to another time, kept so the number of moves per visit can be limited and admins can see
 * what happened. {@code difference} is what the new time costs more (positive) or less (negative).
 */
public record Reschedule(String id, String bookingId, String occurrenceId, Instant from, Instant to,
                         String maidBefore, String maidAfter, BigDecimal difference, Instant at) {

    public Reschedule {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(at, "at");
        difference = difference == null ? BigDecimal.ZERO.setScale(2) : difference;
    }
}
