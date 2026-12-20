package com.example.maidbooking.domain.change;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Where the professional was last, on their way to a visit: only the latest point is kept, and only while they are
 * on the way (cleared once they arrive, start, finish, the visit is cancelled or handed to someone else). Shown only
 * to the visit's customer, and only while fresh.
 */
public record VisitLocation(String occurrenceId, String bookingId, String maidId, double lat, double lng,
                            Double accuracyMeters, Instant recordedAt) {

    /** Beyond this a phone's fix says nothing useful about where someone is. */
    public static final double MAX_ACCURACY_METERS = 10_000;

    public VisitLocation {
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(recordedAt, "recordedAt");
        if (!Double.isFinite(lat) || lat < -90 || lat > 90 || !Double.isFinite(lng) || lng < -180 || lng > 180) {
            throw new ValidationException("lat must be -90 to 90 and lng -180 to 180");
        }
        if (accuracyMeters != null && (!Double.isFinite(accuracyMeters) || accuracyMeters < 0
                || accuracyMeters > MAX_ACCURACY_METERS)) {
            throw new ValidationException("accuracyMeters must be 0 to " + (int) MAX_ACCURACY_METERS);
        }
    }

    /** Recorded no more than {@code fresh} before {@code now}. */
    public boolean isFreshAt(Instant now, Duration fresh) {
        return !recordedAt.isBefore(now.minus(fresh));
    }
}
