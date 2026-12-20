package com.example.maidbooking.domain.discovery;

import java.time.LocalTime;

/** Bands of visit start times, in the maid's local time (start inclusive, end exclusive). */
public enum TimeOfDay {
    MORNING(7, 12),
    AFTERNOON(12, 16),
    EVENING(16, 21);

    private final int fromHour;
    private final int untilHour;

    TimeOfDay(int fromHour, int untilHour) {
        this.fromHour = fromHour;
        this.untilHour = untilHour;
    }

    public boolean contains(LocalTime start) {
        return start.getHour() >= fromHour && start.getHour() < untilHour;
    }
}
