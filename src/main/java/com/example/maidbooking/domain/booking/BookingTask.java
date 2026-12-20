package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;

/**
 * One task of a cart booking, as it was sold: the catalogue service, its name then, how long it was booked for
 * and the skill it needs. The name is kept so the booking reads the same if the catalogue changes later.
 */
public record BookingTask(String serviceId, String name, int minutes, Skill skill) {

    public BookingTask {
        if (serviceId == null || serviceId.isBlank()) {
            throw new ValidationException("A task needs a service id");
        }
        name = name == null || name.isBlank() ? serviceId : name.trim();
        if (minutes <= 0) {
            throw new ValidationException("A task's minutes must be positive");
        }
    }
}
