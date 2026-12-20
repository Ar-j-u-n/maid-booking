package com.example.maidbooking.api.dto;

import java.math.BigDecimal;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;

/**
 * INSTANT: durationMinutes. SCHEDULED: start + end. RECURRING: start + end of the first visit + recurrence.
 * {@code customer} (name, mobile, address) is optional for every type. {@code customerId} is required only
 * without sign-in: a signed-in customer's bookings always belong to her account. {@code tip} (whole rupees, per
 * visit) is optional and goes to the professional in full.
 */
public record CreateBookingRequest(
        @NotBlank String maidId,
        String customerId,
        @NotNull BookingType type,
        @NotNull Skill service,
        OffsetDateTime start,
        OffsetDateTime end,
        Integer durationMinutes,
        @Valid RecurrenceDto recurrence,
        CustomerDto customer,
        BigDecimal tip) {

    public BookingRequest toDomain() {
        return toDomain(customerId);
    }

    public BookingRequest toDomain(String owner) {
        if (owner == null || owner.isBlank()) {
            throw new ValidationException("customerId is required");
        }
        return new BookingRequest(maidId, owner.trim(), type, service,
                start == null ? null : start.toInstant(),
                end == null ? null : end.toInstant(),
                durationMinutes,
                recurrence == null ? null : recurrence.toDomain(),
                customer == null ? null : customer.toDomain(),
                tip);
    }
}
