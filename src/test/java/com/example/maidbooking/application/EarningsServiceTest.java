package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.mondayToSaturday;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.EarningsService.Earnings;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.TestApp;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Asha charges 300.00 an hour; the platform keeps 20%. Now = Mon 4 Jan 2027 09:00 IST. */
class EarningsServiceTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());

    private Booking paid(Maid maid, String from, String to, String key) {
        Booking booking = app.bookScheduled(maid, from, to);
        app.payUpi(booking, null, key);
        return booking;
    }

    private void work(Booking booking, String start, String end) {
        String visit = booking.soleOccurrence().id();
        app.partnerJobs.accept(booking.id());
        app.clock.set(ist(start));
        app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
        app.clock.set(ist(end));
        app.partnerJobs.completeVisit(booking.id(), visit);
    }

    @Test
    void completedVisitsAndKeptCancellationFeesCountAfterCommission() {
        Booking completed = app.bookingService.book(BookingRequest.scheduled(asha.id(), "cust-1", Skill.CLEANING,
                        ist("2027-01-05T10:00"), ist("2027-01-05T11:00"))
                .withCustomer(new CustomerDetails("Priya Sharma", "9876543210", "Flat 4B, 12th Main, Indiranagar")));
        app.payUpi(completed, null, "a");
        Booking halfRefunded = paid(asha, "2027-01-06T10:00", "2027-01-06T12:00", "b"); // 600.00
        Booking lateCancel = paid(asha, "2027-01-07T10:00", "2027-01-07T11:00", "c");
        paid(asha, "2027-01-08T10:00", "2027-01-08T11:00", "d");                       // paid, not done yet
        Booking fullRefund = paid(asha, "2027-01-09T10:00", "2027-01-09T11:00", "e");
        app.cancel(fullRefund, CancellationScope.SINGLE_OCCURRENCE, null);              // 5 days' notice

        work(completed, "2027-01-05T10:00", "2027-01-05T11:00");
        app.clock.set(ist("2027-01-06T08:00"));                                           // 2 h notice: 50% back
        app.cancel(halfRefunded, CancellationScope.SINGLE_OCCURRENCE, null);
        app.clock.set(ist("2027-01-07T09:30"));                                           // 30 min: nothing back
        app.cancel(lateCancel, CancellationScope.SINGLE_OCCURRENCE, null);

        Earnings earnings = app.earningsService.earnings(asha.id(), null, null);

        assertThat(earnings.commissionPercent()).isEqualTo(20);
        assertThat(earnings.total()).isEqualByComparingTo("720.00");
        assertThat(earnings.completedVisits()).isEqualTo(1);
        assertThat(earnings.jobs()).extracting(job -> job.booking().id())
                .containsExactly(lateCancel.id(), halfRefunded.id(), completed.id());
        assertThat(earnings.jobs()).extracting(Earnings::statusOf)
                .containsExactly("CANCELLED", "CANCELLED", "COMPLETED");
        Job half = earnings.jobs().get(1);
        assertThat(half.amountPaid()).isEqualByComparingTo("600.00");
        assertThat(half.refunded()).isEqualByComparingTo("300.00");
        assertThat(half.payout()).isEqualByComparingTo("240.00");
        assertThat(earnings.jobs().get(2).booking().customer().name()).isEqualTo("Priya Sharma");
    }

    @Test
    void defaultRangeIsThirtyDaysBackToSevenDaysAheadInIst() {
        Earnings earnings = app.earningsService.earnings(asha.id(), null, null);

        assertThat(earnings.from()).isEqualTo(LocalDate.parse("2026-12-05"));
        assertThat(earnings.to()).isEqualTo(LocalDate.parse("2027-01-11"));
        assertThat(earnings.total()).isEqualByComparingTo("0");
        assertThat(earnings.jobs()).isEmpty();
    }

    @Test
    void datesAreReadInIstNotUtc() {
        Maid nightShift = app.add(maid().name("Nisha").onlyWindow(mondayToSaturday("00:00", "23:59")).build());
        // Tue 5 Jan 01:00 IST is still Mon 4 Jan in UTC
        work(paid(nightShift, "2027-01-05T01:00", "2027-01-05T02:00", "n"), "2027-01-05T01:00", "2027-01-05T02:00");

        LocalDate tuesday = LocalDate.parse("2027-01-05");
        LocalDate monday = LocalDate.parse("2027-01-04");
        assertThat(app.earningsService.earnings(nightShift.id(), tuesday, tuesday).jobs()).hasSize(1);
        assertThat(app.earningsService.earnings(nightShift.id(), monday, monday).jobs()).isEmpty();
        assertThat(app.earningsService.earnings(nightShift.id(), monday, tuesday).total())
                .isEqualByComparingTo("240.00");
    }

    @Test
    void badRangeAndUnknownMaidAreRefused() {
        assertThatThrownBy(() -> app.earningsService.earnings(asha.id(), LocalDate.parse("2027-01-10"),
                LocalDate.parse("2027-01-01"))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> app.earningsService.earnings("nobody", null, null))
                .isInstanceOf(NotFoundException.class);
    }
}
