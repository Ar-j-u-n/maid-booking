package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.TestApp;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class CancellationServiceTest {

    private final TestApp app = new TestApp(); // now = Mon 4 Jan 09:00
    private final Maid asha = app.add(maid().build());

    private PaymentRecord paymentFor(Booking booking, String occurrenceId) {
        return app.payments.findByBookingId(booking.id()).stream()
                .filter(p -> p.occurrenceId().equals(occurrenceId)).findFirst().orElseThrow();
    }

    @Nested
    class SingleBooking {

        private final Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

        @Test
        void paidBookingCancelledWithEnoughNoticeIsRefundedInFullAndTheSlotIsFreedAtOnce() {
            app.payUpi(booking, null, "k1");

            CancellationResult result = app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            assertThat(result.booking().status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(result.totalRefunded()).isEqualByComparingTo("600.00");
            PaymentRecord payment = paymentFor(booking, booking.soleOccurrence().id());
            assertThat(payment.status()).isEqualTo(PaymentStatus.REFUNDED);
            assertThat(payment.refundedAmount()).isEqualByComparingTo("600.00");
            assertThat(app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00")).isNotNull();
        }

        @Test
        void refundShrinksAsTheVisitGetsCloser() {
            app.payUpi(booking, null, "k1");
            app.clock.set(ist("2027-01-05T07:00")); // 3 h before

            RefundResult refund = app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null).refunds().get(0);

            assertThat(refund.refundAmount()).isEqualByComparingTo("300.00");
            assertThat(refund.rule()).startsWith("PARTIAL_REFUND");
        }

        @Test
        void lateCancellationRefundsNothingAndLeavesThePaymentAsIs() {
            app.payUpi(booking, null, "k1");
            app.clock.set(ist("2027-01-05T09:30"));

            CancellationResult result = app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            assertThat(result.totalRefunded()).isZero();
            assertThat(paymentFor(booking, booking.soleOccurrence().id()).status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(app.gateway.refundsExecuted()).isZero();
        }

        @Test
        void unpaidBookingIsCancelledWithoutARefund() {
            CancellationResult result = app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            assertThat(result.refunds()).containsExactly(RefundResult.notPaid(booking.soleOccurrence().id()));
            assertThat(app.gateway.refundsExecuted()).isZero();
        }

        @Test
        void cancellingTwiceIsRefusedAndRefundsOnlyOnce() {
            app.payUpi(booking, null, "k1");
            app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            assertThatThrownBy(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null))
                    .isInstanceOf(InvalidStateTransitionException.class).hasMessageContaining("already cancelled");
            assertThatThrownBy(() -> app.cancel(booking, CancellationScope.ENTIRE_SERIES, null))
                    .isInstanceOf(InvalidStateTransitionException.class);
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
        }

        @Test
        void visitThatHasAlreadyEndedCannotBeCancelled() {
            app.clock.set(ist("2027-01-05T12:00"));

            assertThatThrownBy(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null))
                    .isInstanceOf(InvalidStateTransitionException.class).hasMessageContaining("already taken place");
        }
    }

    @Nested
    class RecurringBooking {

        // Tuesdays 5, 12, 19, 26 Jan, 10:00-12:00, 600.00 each
        private final Booking weekly = app.bookRecurring(asha, "2027-01-05T10:00", "2027-01-05T12:00",
                RecurrenceRule.times(Frequency.WEEKLY, 4));
        private final List<BookingOccurrence> visits = weekly.occurrences();

        @Test
        void singleOccurrenceCancelsOnlyThatVisit() {
            CancellationResult result = app.cancel(weekly, CancellationScope.SINGLE_OCCURRENCE, visits.get(1).id());

            assertThat(result.booking().occurrences()).extracting(BookingOccurrence::status).containsExactly(
                    OccurrenceStatus.PENDING_PAYMENT, OccurrenceStatus.CANCELLED,
                    OccurrenceStatus.PENDING_PAYMENT, OccurrenceStatus.PENDING_PAYMENT);
            assertThat(result.booking().status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(app.availability.isAvailable(asha, slot("2027-01-12T10:00", "2027-01-12T12:00"))).isTrue();
            assertThat(app.availability.isAvailable(asha, slot("2027-01-19T10:00", "2027-01-19T12:00"))).isFalse();
        }

        @Test
        void singleOccurrenceNeedsAnOccurrenceIdWhenThereAreSeveral() {
            assertThatThrownBy(() -> app.cancel(weekly, CancellationScope.SINGLE_OCCURRENCE, null))
                    .isInstanceOf(ValidationException.class);
        }

        @Test
        void entireSeriesCancelsUpcomingVisitsAndLeavesPastOnesIntact() {
            app.payUpi(weekly, visits.get(0).id(), "k1"); // past by the time we cancel
            app.payUpi(weekly, visits.get(2).id(), "k3"); // upcoming, paid
            app.clock.set(ist("2027-01-13T09:00"));       // 5 and 12 Jan are over

            CancellationResult result = app.cancel(weekly, CancellationScope.ENTIRE_SERIES, null);

            assertThat(result.booking().occurrences()).extracting(BookingOccurrence::status).containsExactly(
                    OccurrenceStatus.CONFIRMED, OccurrenceStatus.PENDING_PAYMENT,
                    OccurrenceStatus.CANCELLED, OccurrenceStatus.CANCELLED);
            assertThat(result.refunds()).extracting(RefundResult::occurrenceId)
                    .containsExactly(visits.get(2).id(), visits.get(3).id());
            assertThat(result.totalRefunded()).isEqualByComparingTo("600.00");
            assertThat(paymentFor(weekly, visits.get(0).id()).status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(paymentFor(weekly, visits.get(2).id()).status()).isEqualTo(PaymentStatus.REFUNDED);
        }

        @Test
        void entireSeriesWithNothingLeftIsRefused() {
            app.cancel(weekly, CancellationScope.ENTIRE_SERIES, null);

            assertThatThrownBy(() -> app.cancel(weekly, CancellationScope.ENTIRE_SERIES, null))
                    .isInstanceOf(InvalidStateTransitionException.class).hasMessageContaining("nothing left");
        }
    }
}
