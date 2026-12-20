package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.IdempotencyConflictException;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.TestApp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());
    private final Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

    private PayCommand pay(PaymentMethod method, Map<String, String> details, String key) {
        return new PayCommand(booking.id(), null, method, details, new IdempotencyKey(key));
    }

    @Test
    void successfulPaymentIsRecordedSeparatelyAndConfirmsTheBooking() {
        PaymentOutcome outcome = app.payUpi(booking, null, "key-1");

        PaymentRecord payment = outcome.payment();
        assertThat(outcome.replayed()).isFalse();
        assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.amount()).isEqualByComparingTo("600.00");
        assertThat(payment.occurrenceId()).isEqualTo(booking.soleOccurrence().id());
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void dispatchesToTheStrategyOfTheChosenMethod() {
        Booking second = app.bookScheduled(asha, "2027-01-05T13:00", "2027-01-05T14:00");
        Booking third = app.bookScheduled(asha, "2027-01-05T15:00", "2027-01-05T16:00");

        PaymentRecord card = app.paymentService.pay(pay(PaymentMethod.CARD, Map.of("cardToken", "tok_visa_4242"), "c")).payment();
        PaymentRecord upi = app.paymentService.pay(new PayCommand(second.id(), null, PaymentMethod.UPI,
                Map.of("vpa", "asha@okbank"), new IdempotencyKey("u"))).payment();
        PaymentRecord wallet = app.paymentService.pay(new PayCommand(third.id(), null, PaymentMethod.WALLET,
                Map.of("walletId", "paytm-123"), new IdempotencyKey("w"))).payment();

        assertThat(List.of(card, upi, wallet)).extracting(PaymentRecord::method)
                .containsExactly(PaymentMethod.CARD, PaymentMethod.UPI, PaymentMethod.WALLET);
        assertThat(List.of(card, upi, wallet)).allMatch(p -> p.status() == PaymentStatus.SUCCEEDED);
    }

    @Test
    void invalidDetailsAreRejectedBeforeChargingAndTheKeyCanBeReused() {
        assertThatThrownBy(() -> app.paymentService.pay(pay(PaymentMethod.UPI, Map.of("vpa", "nope"), "key-1")))
                .isInstanceOf(ValidationException.class);
        assertThat(app.gateway.chargesExecuted()).isZero();

        assertThat(app.payUpi(booking, null, "key-1").payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void retryWithTheSameKeyReturnsTheFirstPaymentWithoutChargingAgain() {
        PaymentOutcome first = app.payUpi(booking, null, "key-1");
        PaymentOutcome retry = app.payUpi(booking, null, "key-1");

        assertThat(retry.replayed()).isTrue();
        assertThat(retry.payment().id()).isEqualTo(first.payment().id());
        assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
        assertThat(app.payments.findByBookingId(booking.id())).hasSize(1);
    }

    @Test
    void sameKeyWithADifferentRequestIsAConflict() {
        app.payUpi(booking, null, "key-1");

        assertThatThrownBy(() -> app.paymentService.pay(pay(PaymentMethod.CARD, Map.of("cardToken", "tok_visa_4242"), "key-1")))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("different payment request");
    }

    @Test
    void simultaneousRequestsWithOneKeyChargeOnce() throws Exception {
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                go.await();
                try {
                    return app.payUpi(booking, null, "same-key").payment().id();
                } catch (IdempotencyConflictException stillRunning) {
                    return "in-progress";
                }
            }));
        }
        go.countDown();
        List<String> ids = new ArrayList<>();
        for (Future<String> result : results) {
            ids.add(result.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
        assertThat(app.payments.findByBookingId(booking.id())).hasSize(1);
        assertThat(ids.stream().filter(id -> !id.equals("in-progress")).distinct()).hasSize(1);
    }

    @Test
    void paidOccurrenceCannotBePaidAgainWithANewKey() {
        app.payUpi(booking, null, "key-1");

        assertThatThrownBy(() -> app.payUpi(booking, null, "key-2"))
                .isInstanceOf(InvalidStateTransitionException.class).hasMessageContaining("already paid");
        assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
    }

    @Test
    void cancelledBookingCannotBePaid() {
        app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

        assertThatThrownBy(() -> app.payUpi(booking, null, "key-1"))
                .isInstanceOf(InvalidStateTransitionException.class).hasMessageContaining("cancelled");
        assertThat(app.gateway.chargesExecuted()).isZero();
    }

    @Test
    void declinedChargeIsRecordedAsFailedAndANewKeyCanRetry() {
        PaymentRecord declined = app.paymentService.pay(pay(PaymentMethod.UPI, Map.of("vpa", "decline@okbank"), "key-1")).payment();

        assertThat(declined.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(declined.failureReason()).contains("Declined");
        assertThat(app.reload(booking).soleOccurrence().status()).isEqualTo(OccurrenceStatus.PENDING_PAYMENT);
        assertThat(app.paymentService.pay(pay(PaymentMethod.UPI, Map.of("vpa", "decline@okbank"), "key-1")).replayed())
                .as("the key stays bound to the failed attempt").isTrue();
        assertThat(app.payUpi(booking, null, "key-2").payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void recurringBookingIsPaidOccurrenceByOccurrence() {
        Booking weekly = app.bookRecurring(asha, "2027-01-06T10:00", "2027-01-06T11:00",
                RecurrenceRule.times(Frequency.WEEKLY, 3));
        List<BookingOccurrence> visits = weekly.occurrences();

        app.payUpi(weekly, visits.get(0).id(), "k1");
        assertThat(app.reload(weekly).status()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        app.payUpi(weekly, visits.get(1).id(), "k2");
        app.payUpi(weekly, visits.get(2).id(), "k3");
        assertThat(app.reload(weekly).status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(app.payments.findByBookingId(weekly.id())).hasSize(3)
                .allSatisfy(p -> assertThat(p.amount()).isEqualByComparingTo("300.00"));
    }

    @Test
    void leavingOutTheVisitPaysEveryUnpaidOneOnceEach() {
        Booking weekly = app.bookRecurring(asha, "2027-01-06T10:00", "2027-01-06T11:00",
                RecurrenceRule.times(Frequency.WEEKLY, 3));
        app.payUpi(weekly, weekly.occurrences().get(0).id(), "first");

        PaymentOutcome rest = app.payUpi(weekly, null, "rest");

        assertThat(rest.payment().occurrenceId()).isEqualTo(weekly.occurrences().get(1).id());
        assertThat(app.reload(weekly).status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(app.gateway.chargesExecuted()).isEqualTo(3);
        assertThat(app.payUpi(weekly, null, "rest").replayed()).isTrue();
        assertThat(app.gateway.chargesExecuted()).isEqualTo(3);
        assertThatThrownBy(() -> app.payUpi(weekly, null, "again"))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo("NOTHING_TO_PAY"));
    }

    @Test
    void occurrenceCancelledWhileChargingGetsItsChargeRefunded() {
        app.gateway.duringCharge(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null));

        assertThatThrownBy(() -> app.payUpi(booking, null, "key-1"))
                .isInstanceOf(ConflictException.class).hasMessageContaining("refunded");

        PaymentRecord payment = app.payments.findByBookingId(booking.id()).get(0);
        assertThat(payment.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.refundedAmount()).isEqualByComparingTo("600.00");
        assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
        assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void unknownBookingOrOccurrenceIsNotFound() {
        assertThatThrownBy(() -> app.paymentService.pay(new PayCommand("nope", null, PaymentMethod.UPI,
                Map.of("vpa", "a@okbank"), new IdempotencyKey("k")))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> app.payUpi(booking, "nope", "k")).isInstanceOf(NotFoundException.class);
    }
}
