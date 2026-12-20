package com.example.maidbooking.domain.change;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Paid visits we couldn't serve: the professional declined or gave up and nobody else could take it, nobody
 * answered in time, or an admin cancelled for the company. The money stays held until the customer chooses, so
 * nothing is lost meanwhile:
 * <ul>
 *   <li>NEW_TIME: the same visits at a time they pick, with whoever is free, at the price they already paid;</li>
 *   <li>REFUND: everything back to where it was paid from;</li>
 *   <li>CREDITS: everything to Money at once, plus a small bonus.</li>
 * </ul>
 * Not chosen within the rules' days, it is refunded as REFUND. Choosing is final.
 *
 * @param occurrenceIds the cancelled visits whose payments are held
 * @param amount        what was paid for them
 * @param newBookingId  for NEW_TIME, the booking made for the new time
 */
public record Recovery(String id, String bookingId, String customerId, Cause cause, List<String> occurrenceIds,
                       BigDecimal amount, Instant createdAt, Choice choice, Instant settledAt, String newBookingId,
                       BigDecimal bonus) {

    public enum Cause { PROFESSIONAL_DECLINED, PROFESSIONAL_GAVE_UP, NO_ANSWER, COMPANY_CANCELLED }

    public enum Choice { NEW_TIME, REFUND, CREDITS }

    public Recovery {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(createdAt, "createdAt");
        occurrenceIds = occurrenceIds == null ? List.of() : List.copyOf(occurrenceIds);
        bonus = bonus == null ? BigDecimal.ZERO.setScale(2) : bonus;
    }

    public boolean isOpen() {
        return choice == null;
    }

    /** Settles it: once only (RECOVERY_SETTLED when chosen before). */
    public Recovery settle(Choice chosen, Instant now, String newBooking, BigDecimal bonusGiven) {
        Objects.requireNonNull(chosen, "chosen");
        if (!isOpen()) {
            throw new InvalidStateTransitionException("You already chose for this booking", "RECOVERY_SETTLED");
        }
        return new Recovery(id, bookingId, customerId, cause, occurrenceIds, amount, createdAt, chosen, now,
                newBooking, bonusGiven);
    }
}
