package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.booking.SlotUnavailableException;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyConflictException;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.support.TestApp;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Booking creation and cancellation are safe to retry with the same Idempotency-Key. */
class IdempotentRequestsTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());
    private final CustomerDetails priya = new CustomerDetails("Priya", "+91 98765 43210", "Flat 4B, 12th Main, Indiranagar");

    private BookingRequest tuesdayTen() {
        return BookingRequest.scheduled(asha.id(), "cust-1", Skill.CLEANING,
                ist("2027-01-05T10:00"), ist("2027-01-05T11:00")).withCustomer(priya);
    }

    private static IdempotencyKey key(String value) {
        return new IdempotencyKey(value);
    }

    @Test
    void repeatingACreateWithTheSameKeyReturnsTheFirstBooking() {
        Idempotent<Booking> first = app.bookingService.book(tuesdayTen(), key("create-1"));
        Idempotent<Booking> again = app.bookingService.book(tuesdayTen(), key("create-1"));

        assertThat(first.replayed()).isFalse();
        assertThat(again.replayed()).isTrue();
        assertThat(again.value().id()).isEqualTo(first.value().id());
        assertThat(app.bookingService.list("cust-1", null)).hasSize(1);
        assertThat(first.value().customer().mobile()).isEqualTo("9876543210");
    }

    @Test
    void aNewKeyForTheSameSlotIsASecondBookingAndIsRefused() {
        app.bookingService.book(tuesdayTen(), key("create-1"));

        assertThatThrownBy(() -> app.bookingService.book(tuesdayTen(), key("create-2")))
                .isInstanceOf(SlotUnavailableException.class);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRefused() {
        app.bookingService.book(tuesdayTen(), key("create-1"));
        BookingRequest other = BookingRequest.scheduled(asha.id(), "cust-1", Skill.CLEANING,
                ist("2027-01-05T12:00"), ist("2027-01-05T13:00"));

        assertThatThrownBy(() -> app.bookingService.book(other, key("create-1")))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different booking request");
    }

    @Test
    void aFailedCreateFreesItsKeySoARetryRunsAgain() {
        app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T11:00"); // someone else
        assertThatThrownBy(() -> app.bookingService.book(tuesdayTen(), key("create-1")))
                .isInstanceOf(SlotUnavailableException.class);

        app.clock.advance(TestApp.HOLD); // their hold runs out

        assertThat(app.bookingService.book(tuesdayTen(), key("create-1")).replayed()).isFalse();
    }

    @Test
    void repeatingACancellationReturnsTheFirstResultAndRefundsOnce() {
        Booking booking = app.bookingService.book(tuesdayTen(), key("create-1")).value();
        app.payUpi(booking, null, "pay-1");
        CancelCommand cancel = new CancelCommand(booking.id(), CancellationScope.SINGLE_OCCURRENCE, null);

        Idempotent<CancellationResult> first = app.cancellationService.cancel(cancel, key("cancel-1"));
        Idempotent<CancellationResult> again = app.cancellationService.cancel(cancel, key("cancel-1"));

        assertThat(again.replayed()).isTrue();
        assertThat(again.value().totalRefunded()).isEqualByComparingTo(first.value().totalRefunded())
                .isEqualByComparingTo("300.00");
        assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CANCELLED);
        assertThatThrownBy(() -> app.cancellationService.cancel(cancel, key("cancel-2")))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting(e -> ((InvalidStateTransitionException) e).code()).isEqualTo("ALREADY_CANCELLED");
    }

    @Test
    void aVisitThatHasStartedCannotBeCancelled() {
        Booking booking = app.bookingService.book(tuesdayTen(), key("create-1")).value();
        app.payUpi(booking, null, "pay-1");
        app.clock.set(ist("2027-01-05T10:00").plus(Duration.ofMinutes(5)));

        assertThatThrownBy(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("already started")
                .extracting(e -> ((InvalidStateTransitionException) e).code()).isEqualTo("ALREADY_STARTED");
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CONFIRMED);
    }
}
