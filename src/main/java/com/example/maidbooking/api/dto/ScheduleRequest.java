package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.partner.WorkSchedule;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Map;
import java.util.Set;

/**
 * Working days, one daily window ({@code from} before {@code to}, on the hour or half hour, local time) and
 * the price per 60-minute visit of every service offered. Checked by {@link WorkSchedule}. {@code openToBoosts}:
 * whether they may be asked for boosted visits outside those hours; left out, it stays as it is.
 */
public record ScheduleRequest(Set<DayOfWeek> days, LocalTime from, LocalTime to, Map<Skill, BigDecimal> services,
                              Boolean openToBoosts) {

    public WorkSchedule toDomain() {
        return new WorkSchedule(days, from, to, services, openToBoosts);
    }
}
