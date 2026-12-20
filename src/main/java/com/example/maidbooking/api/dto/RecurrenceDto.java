package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.booking.RecurrenceRule;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record RecurrenceDto(@NotNull RecurrenceRule.Frequency frequency, Integer count, LocalDate until) {

    public RecurrenceRule toDomain() {
        return new RecurrenceRule(frequency, count, until);
    }
}
