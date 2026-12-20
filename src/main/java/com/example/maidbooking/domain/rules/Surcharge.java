package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Set;

/**
 * Extra charge for a visit that starts in a busy window, shown on the slot itself ("+₹20").
 *
 * @param days   the days it applies on; empty for every day
 * @param from   first start time it applies to (local time)
 * @param until  start times from here on are not charged
 * @param amount in rupees, GST included like every price
 */
public record Surcharge(String label, Set<DayOfWeek> days, LocalTime from, LocalTime until, BigDecimal amount) {

    public Surcharge {
        if (label == null || label.isBlank()) {
            throw new ValidationException("A surcharge needs a label");
        }
        if (from == null || until == null || !from.isBefore(until)) {
            throw new ValidationException("Surcharge '" + label + "': from must be before until");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(BigDecimal.valueOf(1000)) > 0) {
            throw new ValidationException("Surcharge '" + label + "': amount must be ₹1 to ₹1,000");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        days = days == null || days.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(days));
    }

    /** Whether a visit starting at this local time is charged. */
    public boolean appliesTo(LocalDateTime start) {
        LocalTime time = start.toLocalTime();
        return (days.isEmpty() || days.contains(start.getDayOfWeek())) && !time.isBefore(from) && time.isBefore(until);
    }
}
