package com.example.maidbooking.domain.maid;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * When a maid works. Windows describe working hours only; whether the maid is free is worked out on
 * request by also checking her active bookings (see {@link Maid#isAvailableFor}). No list of free slots
 * is ever stored.
 */
public sealed interface AvailabilityWindow permits AvailabilityWindow.Weekly, AvailabilityWindow.OneOff {

    /** True when the whole slot falls inside this window, reading local times in the maid's zone. */
    boolean covers(TimeSlot slot, ZoneId zone);

    /**
     * Repeats every week on the given days, {@code [from, to)} in the maid's local time. A window stays
     * within one day (no overnight shifts), so a slot it covers must start and end on the same local date.
     */
    record Weekly(Set<DayOfWeek> days, LocalTime from, LocalTime to) implements AvailabilityWindow {

        public Weekly {
            if (days == null || days.isEmpty()) {
                throw new ValidationException("A weekly window needs at least one day");
            }
            if (from == null || to == null || !to.isAfter(from)) {
                throw new ValidationException("A weekly window needs from < to on the same day");
            }
            days = Collections.unmodifiableSet(EnumSet.copyOf(days));
        }

        @Override
        public boolean covers(TimeSlot slot, ZoneId zone) {
            ZonedDateTime start = slot.start().atZone(zone);
            ZonedDateTime end = slot.end().atZone(zone);
            return start.toLocalDate().equals(end.toLocalDate())
                    && days.contains(start.getDayOfWeek())
                    && !start.toLocalTime().isBefore(from)
                    && !end.toLocalTime().isAfter(to);
        }
    }

    /** A single extra window, e.g. a one-day availability outside the usual week. */
    record OneOff(TimeSlot window) implements AvailabilityWindow {

        public OneOff {
            if (window == null) {
                throw new ValidationException("A one-off window needs a start and an end");
            }
        }

        @Override
        public boolean covers(TimeSlot slot, ZoneId zone) {
            return window.contains(slot);
        }
    }
}
