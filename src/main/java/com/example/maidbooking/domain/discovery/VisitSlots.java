package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.rules.SlotRules;
import java.time.Duration;
import java.util.ArrayList;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

/**
 * The bookable grid the customer app shows: visits that start every {@code startEvery} from
 * {@code firstStart}, ending by {@code lastEnd} in the maid's local time, at least {@code minimumLead} from
 * now, for today and the next {@code daysAhead} - 1 days. A grid slot is open when the maid works then and
 * has no live booking overlapping it. The values come from the rule set's {@link SlotRules}.
 */
public final class VisitSlots {

    public static final Duration VISIT_LENGTH = Duration.ofHours(1);
    public static final LocalTime FIRST_START = LocalTime.of(7, 0);
    public static final LocalTime LAST_END = LocalTime.of(21, 0);
    public static final int BOOKING_WINDOW_DAYS = 7;

    private final LocalTime firstStart;
    private final LocalTime lastEnd;
    private final Duration startEvery;
    private final Duration minimumLead;
    private final int daysAhead;

    public VisitSlots(Duration minimumLead) {
        this(FIRST_START, LAST_END, VISIT_LENGTH, minimumLead, BOOKING_WINDOW_DAYS);
    }

    private VisitSlots(LocalTime firstStart, LocalTime lastEnd, Duration startEvery, Duration minimumLead, int daysAhead) {
        if (minimumLead == null || minimumLead.isNegative()) {
            throw new IllegalArgumentException("minimumLead must be zero or positive");
        }
        this.firstStart = firstStart;
        this.lastEnd = lastEnd;
        this.startEvery = startEvery;
        this.minimumLead = minimumLead;
        this.daysAhead = daysAhead;
    }

    public static VisitSlots from(SlotRules rules) {
        return new VisitSlots(rules.firstStart(), rules.lastEnd(), rules.startEvery(), rules.minLead(), rules.daysAhead());
    }

    public static VisitSlots standard() {
        return new VisitSlots(Duration.ofMinutes(30));
    }

    /** Rejects a date in the past or beyond the booking window (both read in {@code zone}). */
    public void checkDate(LocalDate date, Instant now, ZoneId zone) {
        if (date == null) {
            throw new ValidationException("date is required");
        }
        LocalDate today = now.atZone(zone).toLocalDate();
        if (date.isBefore(today)) {
            throw new ValidationException("date " + date + " has passed: pick today (" + today + ") or later");
        }
        if (date.isAfter(today.plusDays(daysAhead - 1L))) {
            throw new ValidationException("Bookings open up to " + daysAhead + " days ahead (until "
                    + today.plusDays(daysAhead - 1L) + ")");
        }
    }

    /** Every grid start on {@code date} for a one-hour visit, ignoring the maid and the clock. */
    public List<TimeSlot> grid(LocalDate date, ZoneId zone) {
        return grid(date, zone, VISIT_LENGTH);
    }

    /** Every grid start on {@code date} for a visit of {@code length}, ignoring the maid and the clock. */
    public List<TimeSlot> grid(LocalDate date, ZoneId zone, Duration length) {
        List<TimeSlot> grid = new ArrayList<>();
        long lastStart = lastEnd.toSecondOfDay() / 60 - length.toMinutes();
        for (long minute = firstStart.toSecondOfDay() / 60; minute <= lastStart; minute += startEvery.toMinutes()) {
            LocalTime start = LocalTime.ofSecondOfDay(minute * 60);
            grid.add(TimeSlot.starting(date.atTime(start).atZone(zone).toInstant(), length));
        }
        return grid;
    }

    /** Open one-hour grid slots for the maid on {@code date}, earliest first. */
    public List<TimeSlot> open(Maid maid, LocalDate date, Instant now, Collection<TimeSlot> busy, TimeOfDay band) {
        return open(maid, date, now, busy, band, VISIT_LENGTH);
    }

    /**
     * Open grid slots of {@code length} for the maid on {@code date}, earliest first.
     *
     * @param busy the maid's live bookings around that date
     * @param band only slots starting in this band; null for the whole day
     */
    public List<TimeSlot> open(Maid maid, LocalDate date, Instant now, Collection<TimeSlot> busy, TimeOfDay band,
                               Duration length) {
        Instant earliest = now.plus(minimumLead);
        return grid(date, maid.zone(), length).stream()
                .filter(slot -> !slot.start().isBefore(earliest))
                .filter(slot -> band == null || band.contains(slot.start().atZone(maid.zone()).toLocalTime()))
                .filter(slot -> maid.isAvailableFor(slot, busy))
                .toList();
    }

    /** The whole local day, for looking up the bookings that could overlap its grid. */
    public static TimeSlot day(LocalDate date, ZoneId zone) {
        return TimeSlot.of(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
