package com.example.maidbooking.api;

import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Checks that a signed-in caller owns the record: a customer their bookings and payments, a partner their jobs.
 * Admins pass. With no caller: refused while sign-in is enforced (a second line of defence behind
 * {@link AuthInterceptor}); let through only in the dev profile's {@code auth.enforce=false} mode.
 */
@Component
public class Ownership {

    private final BookingService bookings;
    private final PaymentService payments;
    private final boolean enforce;

    public Ownership(BookingService bookings, PaymentService payments,
                     @Value("${auth.enforce:true}") boolean enforce) {
        this.bookings = bookings;
        this.payments = payments;
        this.enforce = enforce;
    }

    /** True when there is nobody to check against and that is allowed (dev mode); throws when it isn't. */
    private boolean nobody(Principal me) {
        if (me != null) {
            return false;
        }
        if (enforce) {
            throw new UnauthorizedException("Sign in to continue", "SIGN_IN_REQUIRED");
        }
        return true;
    }

    public void booking(Principal me, String bookingId) {
        if (nobody(me) || me.is(Role.ADMIN)) {
            return;
        }
        Booking booking = bookings.get(bookingId);
        boolean mine = me.is(Role.CUSTOMER) ? booking.customerId().equals(me.accountId())
                : booking.maidId().equals(me.maidId());
        if (!mine) {
            throw new ForbiddenException("This booking isn't yours", "NOT_YOURS");
        }
    }

    /**
     * Declining or giving up a job: the professional who has it, or one it was already handed on from, so repeating
     * the request after the booking moved on is answered rather than refused.
     */
    public void bookingOrHandedOn(Principal me, String bookingId) {
        if (nobody(me) || me.is(Role.ADMIN)) {
            return;
        }
        me.require(Role.PARTNER);
        Booking booking = bookings.get(bookingId);
        if (!booking.maidId().equals(me.maidId()) && !booking.dispatch().passedOver(me.maidId())) {
            throw new ForbiddenException("This booking isn't yours", "NOT_YOURS");
        }
    }

    public void payment(Principal me, String paymentId) {
        if (!nobody(me) && !me.is(Role.ADMIN)) {
            booking(me, payments.get(paymentId).bookingId());
        }
    }

    public void maid(Principal me, String maidId) {
        if (!nobody(me) && !me.is(Role.ADMIN)) {
            me.requireMaid(maidId);
        }
    }
}
