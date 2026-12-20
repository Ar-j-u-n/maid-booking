package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Every saved booking tells its customer and its professional at once ({@link LiveUpdates}). Saving is the one
 * place every change to a booking passes through, so no feature can forget to. A booking just handed on, and not
 * yet accepted, also tells the professional it was taken from, so it leaves their list straight away.
 */
public final class LiveBookingRepository implements BookingRepository {

    private final BookingRepository stored;
    private final LiveUpdates live;

    public LiveBookingRepository(BookingRepository stored, LiveUpdates live) {
        this.stored = stored;
        this.live = live;
    }

    @Override
    public Booking save(Booking booking) {
        Booking saved = stored.save(booking);
        List<String> audiences = new ArrayList<>(List.of(LiveUpdates.account(saved.customerId()),
                LiveUpdates.maid(saved.maidId())));
        if (saved.partnerDecision() == PartnerDecision.PENDING) {
            saved.dispatch().previous().map(LiveUpdates::maid).ifPresent(audiences::add);
        }
        live.publish(audiences, new LiveUpdates.Event("booking", saved.id()));
        return saved;
    }

    /** Where bookings are actually kept. */
    public BookingRepository storage() {
        return stored;
    }

    @Override
    public Optional<Booking> findById(String id) {
        return stored.findById(id);
    }

    @Override
    public List<Booking> findAll() {
        return stored.findAll();
    }

    @Override
    public List<TimeSlot> findActiveSlots(String maidId, TimeSlot range, Instant now) {
        return stored.findActiveSlots(maidId, range, now);
    }
}
