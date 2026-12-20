package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BookingRepository {

    /** Inserts or replaces the booking with the same id. */
    Booking save(Booking booking);

    Optional<Booking> findById(String id);

    List<Booking> findAll();

    /**
     * Slots the maid is booked for at {@code now} that overlap {@code range}: confirmed visits and unpaid
     * holds that have not lapsed (see {@link Booking#activeSlots(Instant)}).
     */
    List<TimeSlot> findActiveSlots(String maidId, TimeSlot range, Instant now);
}
