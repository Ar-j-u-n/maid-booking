package com.example.maidbooking.domain.relationship;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.Objects;

/**
 * A professional's rating of the household after a completed visit: 1 to 5 stars and an optional note. One per
 * visit. Only admins read them; the customer never sees them.
 */
public record HouseholdRating(String occurrenceId, String bookingId, String maidId, String customerId, int stars,
                              String note, Instant createdAt) {

    public static final int MAX_NOTE = 300;

    public HouseholdRating {
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(createdAt, "createdAt");
        Stars.check(stars);
        note = note == null ? "" : note.strip();
        if (note.length() > MAX_NOTE) {
            throw ValidationException.field("note", "Keep it to " + MAX_NOTE + " characters");
        }
    }
}
