package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.LocalTime;

/**
 * The bookable grid: visits start every {@code startEveryMinutes} from {@code firstStart} and end by
 * {@code lastEnd} (the professional's local time), at least {@code minLeadMinutes} from now, for today and
 * the next {@code daysAhead} - 1 days. The professional arrives within {@code arrivalWindowMinutes} of the
 * chosen time.
 */
public record SlotRules(LocalTime firstStart, LocalTime lastEnd, int startEveryMinutes, int minLeadMinutes,
                        int daysAhead, int arrivalWindowMinutes) {

    public SlotRules {
        if (firstStart == null || lastEnd == null || !firstStart.isBefore(lastEnd)) {
            throw new ValidationException("The first start must be before the last end");
        }
        if (startEveryMinutes != 15 && startEveryMinutes != 30 && startEveryMinutes != 60) {
            throw new ValidationException("Visits can start every 15, 30 or 60 minutes");
        }
        if (minLeadMinutes < 0 || minLeadMinutes > 24 * 60) {
            throw new ValidationException("The minimum notice must be 0 to 1,440 minutes");
        }
        if (daysAhead < 1 || daysAhead > 60) {
            throw new ValidationException("Bookings can open 1 to 60 days ahead");
        }
        if (arrivalWindowMinutes < 0 || arrivalWindowMinutes > 120) {
            throw new ValidationException("The arrival window must be 0 to 120 minutes");
        }
    }

    public Duration minLead() {
        return Duration.ofMinutes(minLeadMinutes);
    }

    public Duration startEvery() {
        return Duration.ofMinutes(startEveryMinutes);
    }

    public Duration arrivalWindow() {
        return Duration.ofMinutes(arrivalWindowMinutes);
    }
}
