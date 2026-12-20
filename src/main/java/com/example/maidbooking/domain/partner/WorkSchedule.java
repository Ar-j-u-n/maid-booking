package com.example.maidbooking.domain.partner;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a professional sets in the partner app: one weekly window (the same hours on every chosen day) and
 * the services she offers with her price for each (per hour, i.e. per 60-minute visit). Times are on the
 * hour or half hour; {@code to} may also be 23:59 for "until midnight".
 */
public record WorkSchedule(Set<DayOfWeek> days, LocalTime from, LocalTime to, Map<Skill, BigDecimal> prices,
                           Boolean openToBoosts) {

    private static final LocalTime END_OF_DAY = LocalTime.of(23, 59);

    public WorkSchedule {
        if (days == null || days.isEmpty()) {
            throw new ValidationException("days: pick at least one working day");
        }
        days = Collections.unmodifiableSet(EnumSet.copyOf(days));
        if (from == null || to == null) {
            throw new ValidationException("from and to are required");
        }
        if (!onTheHalfHour(from)) {
            throw new ValidationException("from must be on the hour or half hour, e.g. 07:00 or 07:30");
        }
        if (!onTheHalfHour(to) && !to.equals(END_OF_DAY)) {
            throw new ValidationException("to must be on the hour or half hour, e.g. 21:00 or 21:30");
        }
        if (!from.isBefore(to)) {
            throw new ValidationException("from must be before to");
        }
        if (prices == null || prices.isEmpty()) {
            throw new ValidationException("services: offer at least one service with its price");
        }
        Map<Skill, BigDecimal> copy = new EnumMap<>(Skill.class);
        prices.forEach((skill, price) -> {
            if (skill == null) {
                throw new ValidationException("services: unknown service");
            }
            if (price == null || price.signum() <= 0) {
                throw new ValidationException("services: the price for " + skill + " must be more than 0");
            }
            copy.put(skill, price);
        });
        prices = Collections.unmodifiableMap(copy);
    }

    /** Leaves their boost choice as it is. */
    public WorkSchedule(Set<DayOfWeek> days, LocalTime from, LocalTime to, Map<Skill, BigDecimal> prices) {
        this(days, from, to, prices, null);
    }

    /**
     * The professional with these hours, services and prices (base hourly rate = the lowest price), and their
     * boost choice when {@code openToBoosts} is given. Their profile stays; existing bookings are not touched.
     */
    public Maid applyTo(Maid maid) {
        BigDecimal base = prices.values().stream().min(BigDecimal::compareTo).orElseThrow();
        return maid.withSchedule(List.of(new AvailabilityWindow.Weekly(days, from, to)), prices.keySet(),
                new Pricing(base, prices), openToBoosts == null ? maid.openToBoosts() : openToBoosts);
    }

    private static boolean onTheHalfHour(LocalTime time) {
        return time.getSecond() == 0 && time.getNano() == 0 && time.getMinute() % 30 == 0;
    }
}
