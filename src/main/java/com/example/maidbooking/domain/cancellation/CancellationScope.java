package com.example.maidbooking.domain.cancellation;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.time.Instant;
import java.util.List;

/**
 * Which occurrences a cancellation covers. Only a visit that has not started yet can be cancelled: one
 * under way or over (by the clock, or because the professional has started it) is history and is never
 * touched. An unpaid hold that ran out has nothing to cancel.
 * Each refusal carries a stable code (ALREADY_CANCELLED, ALREADY_ENDED, ALREADY_STARTED, HOLD_EXPIRED,
 * NOTHING_TO_CANCEL) for API clients.
 */
public enum CancellationScope {

    /** One occurrence; {@code occurrenceId} may be left out when the booking has only one. */
    SINGLE_OCCURRENCE {
        @Override
        public List<BookingOccurrence> select(Booking booking, String occurrenceId, Instant now) {
            BookingOccurrence occurrence = occurrenceId == null
                    ? booking.soleOccurrence()
                    : booking.occurrence(occurrenceId);
            String id = occurrence.id();
            if (occurrence.status() == OccurrenceStatus.CANCELLED) {
                throw new InvalidStateTransitionException("Occurrence " + id + " is already cancelled", "ALREADY_CANCELLED");
            }
            if (occurrence.visitStarted()) {
                throw new InvalidStateTransitionException(
                        "Occurrence " + id + " has been started by the professional", "ALREADY_STARTED");
            }
            if (occurrence.hasEndedBy(now)) {
                throw new InvalidStateTransitionException("Occurrence " + id + " has already taken place", "ALREADY_ENDED");
            }
            if (occurrence.hasStartedBy(now)) {
                throw new InvalidStateTransitionException("Occurrence " + id + " has already started", "ALREADY_STARTED");
            }
            if (occurrence.status() == OccurrenceStatus.EXPIRED) {
                throw new InvalidStateTransitionException(
                        "Occurrence " + id + " expired before it was paid: there is nothing to cancel", "HOLD_EXPIRED");
            }
            return List.of(occurrence);
        }
    },

    /**
     * Every live occurrence that has not started yet (by the clock or by the professional); past and running
     * ones (paid or not) stay as they are.
     */
    ENTIRE_SERIES {
        @Override
        public List<BookingOccurrence> select(Booking booking, String occurrenceId, Instant now) {
            List<BookingOccurrence> upcoming = booking.occurrences().stream()
                    .filter(BookingOccurrence::isActive)
                    .filter(o -> !o.hasStartedBy(now))
                    .filter(o -> !o.visitStarted())
                    .toList();
            if (upcoming.isEmpty()) {
                throw new InvalidStateTransitionException("Booking " + booking.id() + " has nothing left to cancel",
                        "NOTHING_TO_CANCEL");
            }
            return upcoming;
        }
    };

    /** What "cancel this booking" means when no scope is given: its one visit, or what's left of a series. */
    public static CancellationScope forBooking(Booking booking) {
        return booking.occurrences().size() == 1 ? SINGLE_OCCURRENCE : ENTIRE_SERIES;
    }

    public abstract List<BookingOccurrence> select(Booking booking, String occurrenceId, Instant now);
}
