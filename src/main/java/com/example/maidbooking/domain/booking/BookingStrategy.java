package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * Turns a booking request of one type into the concrete slots to reserve (ascending), checking the
 * fields that type needs. Reserving, pricing and conflict checks are shared and live elsewhere, so a
 * new booking type is one new strategy plus one enum constant.
 */
public interface BookingStrategy {

    BookingType type();

    /**
     * @param zone the maid's time zone, for local-time repetition
     * @param now  the current time from the injected clock
     */
    List<TimeSlot> plan(BookingRequest request, ZoneId zone, Instant now);
}
