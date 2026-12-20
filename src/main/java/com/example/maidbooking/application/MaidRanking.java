package com.example.maidbooking.application;

import com.example.maidbooking.domain.discovery.VisitSlots;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The order professionals are offered a visit in: those near the customer first, then the best rated, then the
 * least busy that day, then by id so the order never wobbles. One rule for a new cart booking and for handing a
 * booking on to someone else.
 */
final class MaidRanking {

    private final AvailabilityService availability;
    private final ZoneId zone;

    MaidRanking(AvailabilityService availability, ZoneId zone) {
        this.availability = availability;
        this.zone = zone;
    }

    List<Maid> rank(List<Maid> candidates, Predicate<Maid> near, LocalDate day) {
        TimeSlot wholeDay = VisitSlots.day(day, zone);
        Map<String, Integer> visitsThatDay = new HashMap<>();
        candidates.forEach(m -> visitsThatDay.put(m.id(), availability.busySlots(m, wholeDay).size()));
        return candidates.stream()
                .sorted(Comparator.comparing((Maid m) -> !near.test(m))
                        .thenComparing(Comparator.comparingDouble(Maid::rating).reversed())
                        .thenComparing(m -> visitsThatDay.get(m.id()))
                        .thenComparing(Maid::id))
                .toList();
    }
}
