package com.example.maidbooking.application;

import com.example.maidbooking.domain.discovery.VisitSlots;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.SlotRules;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Times on the slot grid by day and part of the day ({@link CartService.DayView}): the cart's times, and the times a
 * visit can be moved to, so the apps show them all with the same picker.
 */
final class ChangeTimes {

    private ChangeTimes() {
    }

    /**
     * Every start on the slot grid from {@code now} plus the minimum notice, over the booking window, for a visit of
     * {@code length}, where {@code offer} gives a tag (empty string for none) or empty when the time can't be offered.
     */
    static List<CartService.DayView> days(SlotRules rules, Instant now, ZoneId zone, Duration length,
                                          Function<TimeSlot, Optional<String>> offer) {
        VisitSlots grid = VisitSlots.from(rules);
        LocalDate today = now.atZone(zone).toLocalDate();
        Instant earliest = now.plus(rules.minLead());
        List<CartService.DayView> days = new ArrayList<>();
        for (int d = 0; d < rules.daysAhead(); d++) {
            LocalDate date = today.plusDays(d);
            Map<String, List<CartService.SlotView>> byPeriod = new LinkedHashMap<>();
            for (TimeSlot slot : grid.grid(date, zone, length)) {
                if (slot.start().isBefore(earliest)) {
                    continue;
                }
                Optional<String> tag = offer.apply(slot);
                if (tag.isEmpty()) {
                    continue;
                }
                LocalTime local = slot.start().atZone(zone).toLocalTime();
                byPeriod.computeIfAbsent(period(local), k -> new ArrayList<>())
                        .add(new CartService.SlotView(slot.start(), Labels.time(local),
                                tag.get().isEmpty() ? null : tag.get()));
            }
            if (!byPeriod.isEmpty()) {
                days.add(new CartService.DayView(date, Labels.day(date, today), byPeriod.entrySet().stream()
                        .map(e -> new CartService.PeriodView(e.getKey(), label(e.getKey()), e.getValue()))
                        .toList()));
            }
        }
        return days;
    }

    /** Whether {@code start} is a start the grid offers for a visit of {@code length}. */
    static boolean onGrid(SlotRules rules, Instant start, ZoneId zone, Duration length) {
        LocalDate date = start.atZone(zone).toLocalDate();
        return VisitSlots.from(rules).grid(date, zone, length).stream().anyMatch(s -> s.start().equals(start));
    }

    private static String period(LocalTime time) {
        return time.isBefore(LocalTime.NOON) ? "morning" : time.isBefore(LocalTime.of(17, 0)) ? "afternoon" : "evening";
    }

    private static String label(String period) {
        return switch (period) {
            case "morning" -> Words.say("cart.period.morning");
            case "afternoon" -> Words.say("cart.period.afternoon");
            default -> Words.say("cart.period.evening");
        };
    }
}
