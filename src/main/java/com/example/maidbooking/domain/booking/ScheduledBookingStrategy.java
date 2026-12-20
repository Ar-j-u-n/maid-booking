package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** One window that must start in the future. */
public final class ScheduledBookingStrategy implements BookingStrategy {

    @Override
    public BookingType type() {
        return BookingType.SCHEDULED;
    }

    @Override
    public List<TimeSlot> plan(BookingRequest request, ZoneId zone, Instant now) {
        if (request.recurrence() != null) {
            throw new ValidationException("recurrence is only allowed on RECURRING bookings");
        }
        if (request.durationMinutes() != null) {
            throw new ValidationException("durationMinutes is only for INSTANT bookings: send start and end");
        }
        TimeSlot slot = request.requestedWindow();
        if (!slot.start().isAfter(now)) {
            throw new ValidationException("A SCHEDULED booking must start in the future (now is " + now + ")");
        }
        return List.of(slot);
    }
}
