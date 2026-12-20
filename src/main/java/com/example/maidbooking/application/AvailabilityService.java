package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.Clock;
import java.util.List;

/** Works out on request whether a maid is free: working window AND no overlapping live booking right now. */
public final class AvailabilityService {

    private final BookingRepository bookings;
    private final Clock clock;

    public AvailabilityService(BookingRepository bookings, Clock clock) {
        this.bookings = bookings;
        this.clock = clock;
    }

    public boolean isAvailable(Maid maid, TimeSlot slot) {
        return isAvailable(maid, slot, false);
    }

    /** As above, for a visit that may be {@code boosted}: see {@link Maid#worksAt}. */
    public boolean isAvailable(Maid maid, TimeSlot slot, boolean boosted) {
        return maid.isAvailableFor(slot, busySlots(maid, slot), boosted);
    }

    /** The maid's live bookings that overlap {@code range}. */
    public List<TimeSlot> busySlots(Maid maid, TimeSlot range) {
        return bookings.findActiveSlots(maid.id(), range, clock.instant());
    }
}
