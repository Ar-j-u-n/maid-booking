package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.booking.BookingTask;

/** One task of a booking: the catalogue service, its name and the minutes booked. */
public record TaskResponse(String serviceId, String name, int minutes) {

    public static TaskResponse from(BookingTask task) {
        return new TaskResponse(task.serviceId(), task.name(), task.minutes());
    }
}
