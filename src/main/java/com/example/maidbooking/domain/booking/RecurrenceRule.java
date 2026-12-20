package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.LocalDate;
import java.time.ZonedDateTime;

/**
 * How a recurring booking repeats. Give a {@code count}, an {@code until} date (inclusive, maid's local
 * date), or neither: then it repeats up to the booking horizon.
 */
public record RecurrenceRule(Frequency frequency, Integer count, LocalDate until) {

    public enum Frequency {
        DAILY,
        WEEKLY;

        /** The n-th repetition, in local time, so a 10:00 slot stays at 10:00 across DST changes. */
        public ZonedDateTime advance(ZonedDateTime first, int n) {
            return switch (this) {
                case DAILY -> first.plusDays(n);
                case WEEKLY -> first.plusWeeks(n);
            };
        }
    }

    public RecurrenceRule {
        if (frequency == null) {
            throw new ValidationException("recurrence.frequency is required");
        }
        if (count != null && until != null) {
            throw new ValidationException("Give recurrence.count or recurrence.until, not both");
        }
        if (count != null && count < 1) {
            throw new ValidationException("recurrence.count must be at least 1");
        }
    }

    public static RecurrenceRule times(Frequency frequency, int count) {
        return new RecurrenceRule(frequency, count, null);
    }

    public static RecurrenceRule until(Frequency frequency, LocalDate until) {
        return new RecurrenceRule(frequency, null, until);
    }

    public static RecurrenceRule openEnded(Frequency frequency) {
        return new RecurrenceRule(frequency, null, null);
    }

    public boolean isOpenEnded() {
        return count == null && until == null;
    }
}
