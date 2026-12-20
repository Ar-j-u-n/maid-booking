package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Starts now and lasts {@code durationMinutes}. */
public final class InstantBookingStrategy implements BookingStrategy {

    @Override
    public BookingType type() {
        return BookingType.INSTANT;
    }

    @Override
    public List<TimeSlot> plan(BookingRequest request, ZoneId zone, Instant now) {
        if (request.start() != null || request.end() != null) {
            throw new ValidationException("An INSTANT booking starts now: send durationMinutes, not start/end");
        }
        if (request.recurrence() != null) {
            throw new ValidationException("recurrence is only allowed on RECURRING bookings");
        }
        Integer minutes = request.durationMinutes();
        if (minutes == null || minutes <= 0) {
            throw new ValidationException("durationMinutes must be a positive number for an INSTANT booking");
        }
        return List.of(TimeSlot.starting(now, Duration.ofMinutes(minutes)));
    }
}
