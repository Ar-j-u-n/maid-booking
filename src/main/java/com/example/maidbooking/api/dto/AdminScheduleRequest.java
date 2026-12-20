package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Map;
import java.util.Set;

/** An admin's change to a professional's schedule: as {@link ScheduleRequest}, plus the reason for the audit log. */
public record AdminScheduleRequest(Set<DayOfWeek> days, LocalTime from, LocalTime to, Map<Skill, BigDecimal> services,
                                   Boolean openToBoosts, String reason) {

    public WorkSchedule toDomain() {
        if (days == null || from == null || to == null || services == null) {
            throw new ValidationException("days, from, to and services are required");
        }
        return new WorkSchedule(days, from, to, services, openToBoosts);
    }
}
