package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Repeats the first window daily or weekly and materializes every repetition up to a bounded horizon
 * (e.g. 90 days). An open-ended rule stops at the horizon; a count or until date that would need an
 * occurrence beyond the horizon is rejected, so the customer never gets fewer visits than asked for.
 */
public final class RecurringBookingStrategy implements BookingStrategy {

    private final Duration horizon;

    public RecurringBookingStrategy(Duration horizon) {
        if (horizon == null || horizon.isNegative() || horizon.isZero()) {
            throw new IllegalArgumentException("horizon must be positive");
        }
        this.horizon = horizon;
    }

    @Override
    public BookingType type() {
        return BookingType.RECURRING;
    }

    @Override
    public List<TimeSlot> plan(BookingRequest request, ZoneId zone, Instant now) {
        RecurrenceRule rule = request.recurrence();
        if (rule == null) {
            throw new ValidationException("recurrence is required for a RECURRING booking");
        }
        if (request.durationMinutes() != null) {
            throw new ValidationException("durationMinutes is only for INSTANT bookings: send start and end");
        }
        TimeSlot first = request.requestedWindow();
        if (!first.start().isAfter(now)) {
            throw new ValidationException("The first occurrence must start in the future (now is " + now + ")");
        }
        Instant horizonEnd = now.plus(horizon);
        if (first.start().isAfter(horizonEnd)) {
            throw new ValidationException("The first occurrence is beyond the " + horizon.toDays() + "-day booking horizon");
        }
        ZonedDateTime firstStart = first.start().atZone(zone);
        ZonedDateTime firstEnd = first.end().atZone(zone);
        if (rule.until() != null && rule.until().isBefore(firstStart.toLocalDate())) {
            throw new ValidationException("recurrence.until is before the first occurrence");
        }

        List<TimeSlot> slots = new ArrayList<>();
        for (int n = 0; rule.count() == null || n < rule.count(); n++) {
            ZonedDateTime start = rule.frequency().advance(firstStart, n);
            if (rule.until() != null && start.toLocalDate().isAfter(rule.until())) {
                break;
            }
            if (start.toInstant().isAfter(horizonEnd)) {
                if (rule.isOpenEnded()) {
                    break;
                }
                throw new ValidationException("This recurrence goes beyond the " + horizon.toDays()
                        + "-day booking horizon; lower recurrence.count or move recurrence.until earlier");
            }
            ZonedDateTime end = rule.frequency().advance(firstEnd, n);
            slots.add(TimeSlot.of(start.toInstant(), end.toInstant()));
        }
        return slots;
    }
}
