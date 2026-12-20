package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;

/** The booking's hold on its slot ran out before it was paid; the slot may already belong to someone else. */
public class HoldExpiredException extends InvalidStateTransitionException {

    public HoldExpiredException(String bookingId) {
        super("The hold on booking " + bookingId + " expired before it was paid: book the slot again", "HOLD_EXPIRED");
    }
}
