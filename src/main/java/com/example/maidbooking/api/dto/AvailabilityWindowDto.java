package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import jakarta.validation.constraints.NotNull;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * WEEKLY: days + from/to (local time). ONE_OFF: start/end (ISO-8601 with offset).
 */
public record AvailabilityWindowDto(
        @NotNull Type type,
        Set<DayOfWeek> days,
        LocalTime from,
        LocalTime to,
        OffsetDateTime start,
        OffsetDateTime end) {

    public enum Type { WEEKLY, ONE_OFF }

    public AvailabilityWindow toDomain() {
        return switch (type) {
            case WEEKLY -> new AvailabilityWindow.Weekly(days, from, to);
            case ONE_OFF -> {
                if (start == null || end == null) {
                    throw new ValidationException("A ONE_OFF window needs start and end");
                }
                yield new AvailabilityWindow.OneOff(TimeSlot.of(start.toInstant(), end.toInstant()));
            }
        };
    }

    public static AvailabilityWindowDto from(AvailabilityWindow window) {
        if (window instanceof AvailabilityWindow.Weekly weekly) {
            return new AvailabilityWindowDto(Type.WEEKLY, weekly.days(), weekly.from(), weekly.to(), null, null);
        }
        TimeSlot slot = ((AvailabilityWindow.OneOff) window).window();
        return new AvailabilityWindowDto(Type.ONE_OFF, null, null, null,
                slot.start().atOffset(ZoneOffset.UTC), slot.end().atOffset(ZoneOffset.UTC));
    }

    public static List<AvailabilityWindow> toDomain(List<AvailabilityWindowDto> windows) {
        return windows.stream().map(AvailabilityWindowDto::toDomain).toList();
    }
}
