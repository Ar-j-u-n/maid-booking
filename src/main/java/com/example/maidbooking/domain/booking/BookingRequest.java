package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Everything a customer can ask for. Which time fields apply depends on {@link #type()}; the matching
 * {@link BookingStrategy} checks them.
 */
public record BookingRequest(
        String maidId,
        String customerId,
        BookingType type,
        Skill service,
        Instant start,
        Instant end,
        Integer durationMinutes,
        RecurrenceRule recurrence,
        CustomerDetails customer,
        BigDecimal tip) {

    public BookingRequest {
        if (maidId == null || maidId.isBlank()) {
            throw new ValidationException("maidId is required");
        }
        if (customerId == null || customerId.isBlank()) {
            throw new ValidationException("customerId is required");
        }
        if (type == null) {
            throw new ValidationException("type is required");
        }
        if (service == null) {
            throw new ValidationException("service is required");
        }
    }

    /** A request without a tip. */
    public BookingRequest(String maidId, String customerId, BookingType type, Skill service, Instant start,
                          Instant end, Integer durationMinutes, RecurrenceRule recurrence, CustomerDetails customer) {
        this(maidId, customerId, type, service, start, end, durationMinutes, recurrence, customer, null);
    }

    /** A request without customer details. */
    public BookingRequest(String maidId, String customerId, BookingType type, Skill service, Instant start,
                          Instant end, Integer durationMinutes, RecurrenceRule recurrence) {
        this(maidId, customerId, type, service, start, end, durationMinutes, recurrence, null);
    }

    public BookingRequest withCustomer(CustomerDetails details) {
        return new BookingRequest(maidId, customerId, type, service, start, end, durationMinutes, recurrence, details,
                tip);
    }

    /** The same request with a tip for each visit (in rupees). */
    public BookingRequest withTip(BigDecimal amount) {
        return new BookingRequest(maidId, customerId, type, service, start, end, durationMinutes, recurrence, customer,
                amount);
    }

    public static BookingRequest instant(String maidId, String customerId, Skill service, int durationMinutes) {
        return new BookingRequest(maidId, customerId, BookingType.INSTANT, service, null, null, durationMinutes, null);
    }

    public static BookingRequest scheduled(String maidId, String customerId, Skill service, Instant start, Instant end) {
        return new BookingRequest(maidId, customerId, BookingType.SCHEDULED, service, start, end, null, null);
    }

    public static BookingRequest recurring(String maidId, String customerId, Skill service,
                                           Instant start, Instant end, RecurrenceRule rule) {
        return new BookingRequest(maidId, customerId, BookingType.RECURRING, service, start, end, null, rule);
    }

    /** The requested {@code [start, end)}; both are required for scheduled and recurring bookings. */
    public TimeSlot requestedWindow() {
        if (start == null || end == null) {
            throw new ValidationException("start and end are required for a " + type + " booking");
        }
        return TimeSlot.of(start, end);
    }
}
