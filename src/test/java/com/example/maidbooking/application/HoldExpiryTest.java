package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.HoldExpiredException;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.support.TestApp;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** An unpaid one-off booking holds its slot for 10 minutes (TestApp.HOLD), then lets go. */
class HoldExpiryTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());
    private final Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T11:00");

    @Test
    void holdBlocksTheSlotUntilItExpires() {
        assertThat(booking.holdExpiresAt()).isEqualTo(app.clock.instant().plus(TestApp.HOLD));

        app.clock.advance(Duration.ofMinutes(9));
        assertThat(app.availability.isAvailable(asha, slot("2027-01-05T10:00", "2027-01-05T11:00"))).isFalse();
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        app.clock.advance(Duration.ofMinutes(1));
        assertThat(app.availability.isAvailable(asha, slot("2027-01-05T10:00", "2027-01-05T11:00"))).isTrue();
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(app.bookingService.list("cust-1", null)).extracting(Booking::status)
                .containsExactly(BookingStatus.EXPIRED);
    }

    @Test
    void anotherCustomerCanBookTheSlotOnceTheHoldHasExpired() {
        app.clock.advance(TestApp.HOLD);

        Booking second = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T11:00");

        assertThat(second.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @Test
    void expiredHoldIsNotCharged() {
        app.clock.advance(TestApp.HOLD);

        assertThatThrownBy(() -> app.payUpi(booking, null, "k1"))
                .isInstanceOf(HoldExpiredException.class)
                .extracting(e -> ((HoldExpiredException) e).code()).isEqualTo("HOLD_EXPIRED");
        assertThat(app.gateway.chargesExecuted()).isZero();
    }

    @Test
    void paymentThatFinishesJustAfterTheHoldStillConfirmsIfTheSlotIsFree() {
        app.clock.advance(Duration.ofMinutes(9));
        app.gateway.duringCharge(() -> app.clock.advance(Duration.ofMinutes(2))); // slow bank

        PaymentOutcome outcome = app.payUpi(booking, null, "k1");

        assertThat(outcome.payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void paymentThatFinishesAfterSomeoneElseTookTheSlotIsRefunded() {
        app.clock.advance(Duration.ofMinutes(9));
        app.gateway.duringCharge(() -> {
            app.clock.advance(Duration.ofMinutes(2));
            app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T11:00"); // the slot is free again: taken
        });

        assertThatThrownBy(() -> app.payUpi(booking, null, "k1")).isInstanceOf(HoldExpiredException.class);

        assertThat(app.reload(booking).soleOccurrence().status()).isEqualTo(OccurrenceStatus.EXPIRED);
        assertThat(app.paymentService.listForBooking(booking.id())).singleElement()
                .satisfies(p -> assertThat(p.status()).isEqualTo(PaymentStatus.REFUNDED));
        assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
    }

    @Test
    void anExpiredHoldHasNothingToCancel() {
        app.clock.advance(TestApp.HOLD);

        assertThatThrownBy(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting(e -> ((InvalidStateTransitionException) e).code()).isEqualTo("HOLD_EXPIRED");
    }

    @Test
    void paidBookingIsNotAffectedByTheHold() {
        app.payUpi(booking, null, "k1");
        app.clock.advance(Duration.ofHours(1));

        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(app.availability.isAvailable(asha, slot("2027-01-05T10:00", "2027-01-05T11:00"))).isFalse();
    }

    @Test
    void recurringSeriesHasNoHoldLimit() {
        Booking weekly = app.bookRecurring(asha, "2027-01-05T15:00", "2027-01-05T16:00",
                RecurrenceRule.times(Frequency.WEEKLY, 3));
        app.clock.advance(Duration.ofDays(1));

        assertThat(weekly.holdExpiresAt()).isNull();
        assertThat(app.reload(weekly).status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(app.availability.isAvailable(asha, slot("2027-01-12T15:00", "2027-01-12T16:00"))).isFalse();
    }
}
