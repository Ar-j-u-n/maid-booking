package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.support.TestApp;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The professional's side of a booking. Now = Mon 4 Jan 2027 09:00 IST; the usual visit is Tue 5 Jan
 * 10:00-12:00 (600.00).
 */
class PartnerJobServiceTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());
    private final Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");
    private final String visit = booking.soleOccurrence().id();

    private static void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo(code));
    }

    private Booking paidAndAccepted() {
        app.payUpi(booking, null, "pay-1");
        return app.partnerJobs.accept(booking.id());
    }

    private static String wrongCode(Booking booking) {
        return booking.startCode().equals("0000") ? "0001" : "0000";
    }

    private PaymentRecord payment() {
        return app.payments.findByBookingId(booking.id()).get(0);
    }

    @Test
    void newBookingsArePendingWithAFourDigitStartCode() {
        assertThat(booking.partnerDecision()).isEqualTo(PartnerDecision.PENDING);
        assertThat(booking.startCode()).matches("[0-9]{4}");
        assertThat(booking.soleOccurrence().visitStatus()).isEqualTo(VisitStatus.SCHEDULED);
        assertThat(booking.soleOccurrence().startedAt()).isNull();
    }

    @Nested
    class Jobs {

        @Test
        void anUnpaidHoldIsNotAJobAndAPaidOneIs() {
            Booking unpaid = app.bookScheduled(asha, "2027-01-05T14:00", "2027-01-05T15:00");
            app.payUpi(booking, null, "pay-1");

            List<Job> jobs = app.partnerJobs.jobs(asha.id());

            assertThat(jobs).extracting(job -> job.booking().id()).containsExactly(booking.id())
                    .doesNotContain(unpaid.id());
            assertThat(jobs.get(0).amountPaid()).isEqualByComparingTo("600.00");
            assertThat(jobs.get(0).payout()).isEqualByComparingTo("480.00");
            assertThat(jobs.get(0).booking().partnerDecision()).isEqualTo(PartnerDecision.PENDING);
        }

        @Test
        void anExpiredHoldIsNotAJob() {
            app.clock.advance(TestApp.HOLD.plusMinutes(1));

            assertThat(app.partnerJobs.jobs(asha.id())).isEmpty();
        }

        @Test
        void aFullyRefundedCancellationStaysListedWithPayoutZero() {
            app.payUpi(booking, null, "pay-1");
            app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null); // 25 h notice: full refund

            Job job = app.partnerJobs.jobs(asha.id()).get(0);

            assertThat(job.occurrence().status()).isEqualTo(OccurrenceStatus.CANCELLED);
            assertThat(job.refunded()).isEqualByComparingTo("600.00");
            assertThat(job.payout()).isEqualByComparingTo("0.00");
        }

        @Test
        void jobsAreSortedByStartAndBelongToTheMaid() {
            Booking earlier = app.bookScheduled(asha, "2027-01-05T08:00", "2027-01-05T09:00");
            Maid other = app.add(maid().name("Meena").build());
            Booking someoneElses = app.bookScheduled(other, "2027-01-05T08:00", "2027-01-05T09:00");
            app.payUpi(booking, null, "pay-1");
            app.payUpi(earlier, null, "pay-2");
            app.payUpi(someoneElses, null, "pay-3");

            assertThat(app.partnerJobs.jobs(asha.id())).extracting(job -> job.booking().id())
                    .containsExactly(earlier.id(), booking.id());
        }

        @Test
        void unknownMaidIsNotFound() {
            assertThatThrownBy(() -> app.partnerJobs.jobs("nobody")).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class Accept {

        @Test
        void needsAPaidVisit() {
            assertConflict(() -> app.partnerJobs.accept(booking.id()), "NOT_PAID");
        }

        @Test
        void acceptsOnceAndRepeatingChangesNothing() {
            Booking accepted = paidAndAccepted();

            Booking again = app.partnerJobs.accept(booking.id());

            assertThat(accepted.partnerDecision()).isEqualTo(PartnerDecision.ACCEPTED);
            assertThat(again).isEqualTo(accepted);
            assertThat(app.reload(booking).partnerDecision()).isEqualTo(PartnerDecision.ACCEPTED);
        }

        @Test
        void aDeclinedOrCancelledBookingIsNotAcceptable() {
            app.payUpi(booking, null, "pay-1");
            app.partnerJobs.decline(booking.id());
            assertConflict(() -> app.partnerJobs.accept(booking.id()), "NOT_ACCEPTABLE");

            Booking cancelled = app.bookScheduled(asha, "2027-01-06T10:00", "2027-01-06T11:00");
            app.payUpi(cancelled, null, "pay-2");
            app.cancel(cancelled, CancellationScope.SINGLE_OCCURRENCE, null);
            assertConflict(() -> app.partnerJobs.accept(cancelled.id()), "NOT_ACCEPTABLE");
        }

        @Test
        void unknownBookingIsNotFound() {
            assertThatThrownBy(() -> app.partnerJobs.accept("nope")).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class Decline {

        @Test
        void refundsInFullEvenInsideTwoHoursAndFreesTheSlot() {
            app.payUpi(booking, null, "pay-1");
            app.clock.set(ist("2027-01-05T09:00")); // 1 h before: a customer would get nothing back

            Dispatcher.Handover result = app.partnerJobs.decline(booking.id());

            assertThat(result.booking().partnerDecision()).isEqualTo(PartnerDecision.DECLINED);
            assertThat(result.booking().status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(result.totalRefunded()).isEqualByComparingTo("600.00");
            assertThat(result.refunds()).extracting(RefundResult::rule).containsExactly("FULL_REFUND");
            assertThat(payment().status()).isEqualTo(PaymentStatus.REFUNDED);
            assertThat(payment().refundedAmount()).isEqualByComparingTo("600.00");
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
            assertThat(app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00")).isNotNull();
        }

        @Test
        void decliningAgainChangesNothingAndRefundsOnlyOnce() {
            app.payUpi(booking, null, "pay-1");
            Dispatcher.Handover first = app.partnerJobs.decline(booking.id());

            Dispatcher.Handover again = app.partnerJobs.decline(booking.id());

            assertThat(again.booking()).isEqualTo(first.booking());
            assertThat(again.refunds()).isEmpty();
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
            assertThat(payment().refundedAmount()).isEqualByComparingTo("600.00");
        }

        @Test
        void anAcceptedBookingCannotBeDeclined() {
            paidAndAccepted();

            assertConflict(() -> app.partnerJobs.decline(booking.id()), "ALREADY_ACCEPTED");
            assertThat(app.gateway.refundsExecuted()).isZero();
        }

        @Test
        void aRefundedCustomerCancellationIsNotRefundedAgain() {
            app.payUpi(booking, null, "pay-1");
            app.clock.set(ist("2027-01-05T07:00")); // 3 h notice: the customer gets 50%
            app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            Dispatcher.Handover result = app.partnerJobs.decline(booking.id());

            assertThat(result.refunds()).isEmpty();
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
            assertThat(payment().refundedAmount()).isEqualByComparingTo("300.00");
        }

        @Test
        void aSeriesKeepsItsPastVisitsAndRefundsTheRest() {
            // Tuesdays 5, 12 and 19 Jan, 14:00-16:00 (600.00); the first two are paid, the third is not
            Booking weekly = app.bookRecurring(asha, "2027-01-05T14:00", "2027-01-05T16:00",
                    RecurrenceRule.times(Frequency.WEEKLY, 3));
            List<BookingOccurrence> visits = weekly.occurrences();
            app.payUpi(weekly, visits.get(0).id(), "w1");
            app.payUpi(weekly, visits.get(1).id(), "w2");
            app.clock.set(ist("2027-01-06T09:00"));

            Dispatcher.Handover result = app.partnerJobs.decline(weekly.id());

            assertThat(result.booking().occurrences()).extracting(BookingOccurrence::status).containsExactly(
                    OccurrenceStatus.CONFIRMED, OccurrenceStatus.CANCELLED, OccurrenceStatus.CANCELLED);
            assertThat(result.totalRefunded()).isEqualByComparingTo("600.00");
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
        }
    }

    @Nested
    class StartAndComplete {

        @Test
        void startNeedsAnAcceptedBooking() {
            app.payUpi(booking, null, "pay-1");
            app.clock.set(ist("2027-01-05T10:00"));

            assertConflict(() -> app.partnerJobs.startVisit(booking.id(), visit, booking.startCode()), "NOT_ACCEPTED");
        }

        @Test
        void startNeedsTheCustomersCode() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T10:00"));

            assertConflict(() -> app.partnerJobs.startVisit(booking.id(), visit, wrongCode(booking)),
                    "WRONG_START_CODE");
            assertConflict(() -> app.partnerJobs.startVisit(booking.id(), visit, null), "WRONG_START_CODE");
        }

        @Test
        void startOpensFifteenMinutesBeforeTheSlot() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T09:44"));
            assertConflict(() -> app.partnerJobs.startVisit(booking.id(), visit, booking.startCode()), "TOO_EARLY");

            app.clock.set(ist("2027-01-05T09:45"));
            Booking started = app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());

            assertThat(started.soleOccurrence().visitStatus()).isEqualTo(VisitStatus.IN_PROGRESS);
            assertThat(started.soleOccurrence().startedAt()).isEqualTo(ist("2027-01-05T09:45"));
            assertThat(started.soleOccurrence().status()).isEqualTo(OccurrenceStatus.CONFIRMED);
        }

        @Test
        void startingAgainChangesNothing() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T10:00"));
            Booking started = app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
            app.clock.set(ist("2027-01-05T10:05"));

            Booking again = app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());

            assertThat(again).isEqualTo(started);
            assertThat(again.soleOccurrence().startedAt()).isEqualTo(ist("2027-01-05T10:00"));
        }

        @Test
        void aVisitThatHasEndedCannotStart() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T12:00"));

            assertConflict(() -> app.partnerJobs.startVisit(booking.id(), visit, booking.startCode()), "ALREADY_ENDED");
        }

        @Test
        void anUnpaidVisitOfAnAcceptedSeriesCannotStart() {
            Booking weekly = app.bookRecurring(asha, "2027-01-05T14:00", "2027-01-05T15:00",
                    RecurrenceRule.times(Frequency.WEEKLY, 2));
            app.payUpi(weekly, weekly.occurrences().get(0).id(), "w1");
            app.partnerJobs.accept(weekly.id());
            app.clock.set(ist("2027-01-12T14:00"));

            assertConflict(() -> app.partnerJobs.startVisit(weekly.id(), weekly.occurrences().get(1).id(),
                    weekly.startCode()), "NOT_PAID");
        }

        @Test
        void completeNeedsAStartedVisitAndRepeatingChangesNothing() {
            paidAndAccepted();
            assertConflict(() -> app.partnerJobs.completeVisit(booking.id(), visit), "NOT_STARTED");

            app.clock.set(ist("2027-01-05T10:00"));
            app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
            app.clock.set(ist("2027-01-05T11:50"));
            Booking done = app.partnerJobs.completeVisit(booking.id(), visit);
            app.clock.set(ist("2027-01-05T12:30"));
            Booking again = app.partnerJobs.completeVisit(booking.id(), visit);

            assertThat(done.soleOccurrence().visitStatus()).isEqualTo(VisitStatus.COMPLETED);
            assertThat(done.soleOccurrence().completedAt()).isEqualTo(ist("2027-01-05T11:50"));
            assertThat(again).isEqualTo(done);
            assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CONFIRMED);
        }

        @Test
        void theCustomerCannotCancelAVisitTheProfessionalHasStarted() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T09:50")); // before the slot: only the professional's start blocks it
            app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());

            assertConflict(() -> app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null), "ALREADY_STARTED");
            assertConflict(() -> app.cancel(booking, CancellationScope.ENTIRE_SERIES, null), "NOTHING_TO_CANCEL");
            assertThat(app.gateway.refundsExecuted()).isZero();
        }
    }
}
