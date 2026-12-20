package com.example.maidbooking.domain.relationship;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A customer's rating of one completed visit: 1 to 5 stars, tags picked from a fixed list, and an optional comment.
 * One per visit ({@code occurrenceId}), never changed.
 */
public record VisitRating(String occurrenceId, String bookingId, String customerId, String maidId, int stars,
                          List<String> tags, String comment, Instant createdAt) {

    public static final int MAX_COMMENT = 300;

    public VisitRating {
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(createdAt, "createdAt");
        Stars.check(stars);
        tags = tags == null ? List.of() : List.copyOf(tags);
        comment = comment == null ? "" : comment.strip();
        if (comment.length() > MAX_COMMENT) {
            throw ValidationException.field("comment", "Keep it to " + MAX_COMMENT + " characters");
        }
    }
}
