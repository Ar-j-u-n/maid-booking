package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bookings are immutable, so a save is one atomic map put and readers always see a whole booking.
 * A per-maid index keeps the busy-slot query to that maid's bookings.
 */
public final class InMemoryBookingRepository implements BookingRepository {

    private final Map<String, Booking> bookings = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> bookingIdsByMaid = new ConcurrentHashMap<>();

    @Override
    public Booking save(Booking booking) {
        bookingIdsByMaid.computeIfAbsent(booking.maidId(), id -> ConcurrentHashMap.newKeySet()).add(booking.id());
        bookings.put(booking.id(), booking);
        return booking;
    }

    @Override
    public Optional<Booking> findById(String id) {
        return Optional.ofNullable(id == null ? null : bookings.get(id));
    }

    @Override
    public List<Booking> findAll() {
        return List.copyOf(bookings.values());
    }

    @Override
    public List<TimeSlot> findActiveSlots(String maidId, TimeSlot range, Instant now) {
        return bookingIdsByMaid.getOrDefault(maidId, Set.of()).stream()
                .map(bookings::get)
                .flatMap(booking -> booking.activeSlots(now).stream())
                .filter(range::overlaps)
                .toList();
    }
}
