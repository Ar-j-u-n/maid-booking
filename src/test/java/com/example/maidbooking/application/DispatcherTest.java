package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.support.TestApp;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Handing a booking on. Now = Mon 4 Jan 2027 09:00 IST; Asha's booking is Tue 5 Jan 10:00-12:00 (600.00), paid.
 * Priya (rated higher) and Farida (same area) can also clean; Deepa only cooks.
 */
class DispatcherTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().name("Asha").build());
    private final Maid priya = app.add(maid().name("Priya").locality("HSR Layout").rating(4.9).build());
    private final Maid deepa = app.add(maid().name("Deepa").skills(Skill.COOKING).rating(5.0).build());
    private final Booking booking = paid(app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00"), "pay-1");

    private Booking paid(Booking booking, String key) {
        app.payUpi(booking, null, key);
        return app.reload(booking);
    }

    private static void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo(code));
    }

    @Nested
    class Decline {

        @Test
        void goesToTheBestFreeProfessionalWhoDoesTheWorkWithNoRefund() {
            Dispatcher.Handover handover = app.partnerJobs.decline(booking.id());

            assertThat(handover.handedOn()).isTrue();
            assertThat(handover.to()).isEqualTo(priya.id()); // Deepa is rated higher but doesn't clean
            Booking moved = app.reload(booking);
            assertThat(moved.maidId()).isEqualTo(priya.id());
            assertThat(moved.partnerDecision()).isEqualTo(PartnerDecision.PENDING);
            assertThat(moved.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(moved.activeTotal()).isEqualByComparingTo("600.00");
            assertThat(moved.startCode()).isEqualTo(booking.startCode());
            assertThat(moved.dispatch().passedOver()).containsExactly(asha.id());
            assertThat(app.gateway.refundsExecuted()).isZero();
        }

        @Test
        void someoneNearTheCustomerIsAskedFirst() {
            Maid farida = app.add(maid().name("Farida").locality("Indiranagar").rating(4.0).build());

            assertThat(app.partnerJobs.decline(booking.id()).to()).isEqualTo(farida.id());
        }

        @Test
        void aBusyProfessionalIsSkipped() {
            app.bookScheduled(priya, "2027-01-05T11:00", "2027-01-05T13:00");

            Dispatcher.Handover handover = app.partnerJobs.decline(booking.id());

            assertThat(handover.withdrawn()).isTrue();
            assertThat(handover.totalRefunded()).isEqualByComparingTo("600.00");
            assertThat(app.reload(booking).partnerDecision()).isEqualTo(PartnerDecision.DECLINED);
        }

        @Test
        void neverGoesBackToSomeoneWhoPassedOnIt() {
            app.partnerJobs.decline(booking.id()); // Asha -> Priya

            Dispatcher.Handover second = app.partnerJobs.decline(booking.id(), priya.id());

            assertThat(second.withdrawn()).isTrue();
            assertThat(second.totalRefunded()).isEqualByComparingTo("600.00");
            assertThat(app.reload(booking).maidId()).isEqualTo(priya.id());
        }

        @Test
        void aRepeatAfterItMovedOnChangesNothing() {
            app.partnerJobs.decline(booking.id(), asha.id());

            Dispatcher.Handover again = app.partnerJobs.decline(booking.id(), asha.id());

            assertThat(again.to()).isEqualTo(priya.id());
            assertThat(again.refunds()).isEmpty();
            assertThat(app.reload(booking).maidId()).isEqualTo(priya.id());
            assertThat(app.reload(booking).dispatch().passedOver()).containsExactly(asha.id());
        }

        @Test
        void anAcceptedBookingIsGivenUpNotDeclined() {
            app.partnerJobs.accept(booking.id());

            assertConflict(() -> app.partnerJobs.decline(booking.id()), "ALREADY_ACCEPTED");
        }
    }

    @Nested
    class GiveUp {

        @Test
        void anAcceptedJobGoesToSomeoneElseWhoMustAcceptAfresh() {
            app.partnerJobs.accept(booking.id());

            Dispatcher.Handover handover = app.partnerJobs.giveUp(booking.id(), asha.id());

            assertThat(handover.to()).isEqualTo(priya.id());
            assertThat(app.reload(booking).partnerDecision()).isEqualTo(PartnerDecision.PENDING);
        }

        @Test
        void notOnceTheVisitIsUnderWay() {
            app.partnerJobs.accept(booking.id());
            app.clock.set(ist("2027-01-05T10:00"));
            app.partnerJobs.startVisit(booking.id(), booking.soleOccurrence().id(), booking.startCode());

            assertConflict(() -> app.partnerJobs.giveUp(booking.id(), asha.id()), "VISIT_STARTED");
        }
    }

    @Nested
    class NoAnswer {

        @Test
        void afterTheTimeToAcceptTheBookingIsHandedOn() {
            app.clock.set(ist("2027-01-04T09:14"));
            assertThat(app.dispatcher.handOnUnanswered()).isEmpty();

            app.clock.set(ist("2027-01-04T09:15"));
            assertThat(app.dispatcher.handOnUnanswered()).singleElement()
                    .satisfies(h -> assertThat(h.to()).isEqualTo(priya.id()));

            // Priya now has her own 15 minutes, from when she was asked
            app.clock.set(ist("2027-01-04T09:29"));
            assertThat(app.dispatcher.handOnUnanswered()).isEmpty();
        }

        @Test
        void anAcceptedBookingIsLeftAlone() {
            app.partnerJobs.accept(booking.id());
            app.clock.set(ist("2027-01-04T10:00"));

            assertThat(app.dispatcher.handOnUnanswered()).isEmpty();
            assertThat(app.reload(booking).maidId()).isEqualTo(asha.id());
        }

        @Test
        void withNobodyElseFreeItWaitsUntilShortlyBeforeTheVisitThenRefunds() {
            paid(app.bookScheduled(priya, "2027-01-05T09:00", "2027-01-05T13:00"), "pay-priya");

            app.clock.set(ist("2027-01-04T10:00"));
            assertThat(app.dispatcher.handOnUnanswered()).filteredOn(h -> h.booking().id().equals(booking.id()))
                    .singleElement().satisfies(h -> assertThat(h.handedOn() || h.withdrawn()).isFalse());
            assertThat(app.reload(booking).partnerDecision()).isEqualTo(PartnerDecision.PENDING);

            app.clock.set(ist("2027-01-05T09:45"));
            assertThat(app.dispatcher.handOnUnanswered()).filteredOn(h -> h.booking().id().equals(booking.id()))
                    .singleElement().satisfies(h -> assertThat(h.totalRefunded()).isEqualByComparingTo("600.00"));
            assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CANCELLED);
        }

        @Test
        void anUnpaidHoldIsNobodysJobYet() {
            app.bookScheduled(asha, "2027-01-06T10:00", "2027-01-06T11:00");
            app.clock.set(ist("2027-01-04T09:09"));

            assertThat(app.dispatcher.handOnUnanswered()).isEmpty();
        }
    }
}
