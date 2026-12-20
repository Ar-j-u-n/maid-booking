package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.CancellationRules;
import com.example.maidbooking.domain.rules.PartnerRules;
import com.example.maidbooking.domain.rules.RefundTier;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Rule versions: what new bookings are sold under, and how each booking keeps its own. */
class RuleBookTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build()); // 300/h, Mon-Sat 08:00-20:00
    private final Principal admin = new Principal("acc-admin", Role.ADMIN, null, "s-1");

    private RuleSet publishStricterRules(java.time.Instant from) {
        RuleSet v1 = app.rules.current();
        return app.rules.publish(admin, from, "Pronto-style refunds",
                v1.pricing(), v1.slots(),
                new CancellationRules(List.of(new RefundTier(6, 100), new RefundTier(3, 50))),
                new PartnerRules(25));
    }

    private Booking bookAndPay(String from, String to, String tip) {
        BookingRequest request = BookingRequest.scheduled(asha.id(), "cust-1", Skill.CLEANING, ist(from), ist(to));
        Booking booking = app.bookingService.book(tip == null ? request : request.withTip(new BigDecimal(tip)));
        app.payUpi(booking, null, "pay-" + booking.id());
        return app.reload(booking);
    }

    @Test
    void versionOneIsSavedOnFirstUse() {
        assertThat(app.rules.current().version()).isEqualTo(1);
        assertThat(app.ruleSets.findAll()).hasSize(1);
    }

    @Test
    void aBookingKeepsTheRulesItWasSoldUnder() {
        Booking before = bookAndPay("2027-01-05T10:00", "2027-01-05T11:00", null);
        publishStricterRules(null);
        Booking after = bookAndPay("2027-01-05T12:00", "2027-01-05T13:00", null);
        assertThat(before.ruleVersion()).isEqualTo(1);
        assertThat(after.ruleVersion()).isEqualTo(2);

        app.clock.advance(Duration.ofHours(5)); // 20 h before the first visit, 22 h before the second
        // Version 1: under 24 h is 50%. Version 2: 6 h or more is a full refund.
        assertThat(app.cancel(before, CancellationScope.SINGLE_OCCURRENCE, null).totalRefunded()).isEqualByComparingTo("150.00");
        assertThat(app.cancel(after, CancellationScope.SINGLE_OCCURRENCE, null).totalRefunded()).isEqualByComparingTo("300.00");
    }

    @Test
    void commissionComesFromTheBookingsVersionAndTipsGoToThePartner() {
        Booking tipped = bookAndPay("2027-01-05T10:00", "2027-01-05T11:00", "30");
        BookingOccurrence visit = tipped.soleOccurrence();
        assertThat(visit.price()).isEqualByComparingTo("330.00");
        assertThat(visit.tip()).isEqualByComparingTo("30.00");
        publishStricterRules(null); // 25% from now on: this booking stays at 20%

        assertThat(app.partnerJobs.jobs(asha.id()).get(0).payout()).isEqualByComparingTo("270.00");
    }

    @Test
    void aWeekendMorningBookingCarriesItsSurcharge() {
        BookingOccurrence saturday = bookAndPay("2027-01-09T09:00", "2027-01-09T10:00", null).soleOccurrence();

        assertThat(saturday.surcharge()).isEqualByComparingTo("20.00");
        assertThat(saturday.price()).isEqualByComparingTo("320.00");
    }

    @Test
    void aFutureVersionWaitsForItsTimeAndThePastIsClosed() {
        publishStricterRules(ist("2027-01-05T00:00"));
        assertThat(app.rules.current().version()).isEqualTo(1);
        app.clock.advance(Duration.ofHours(15));
        assertThat(app.rules.current().version()).isEqualTo(2);

        assertThatThrownBy(() -> publishStricterRules(ist("2027-01-04T00:00"))).isInstanceOf(ValidationException.class);
        Principal customer = new Principal("acc-1", Role.CUSTOMER, null, "s-2");
        assertThatThrownBy(() -> app.rules.publish(customer, null, "", app.rules.current().pricing(),
                app.rules.current().slots(), app.rules.current().cancellation(), app.rules.current().partner()))
                .isInstanceOf(ForbiddenException.class);
        assertThat(app.auditLog.recent(10, "v2", null)).extracting(e -> e.action()).containsExactly("RULES_PUBLISHED");
    }

    @Test
    void aVersionBasedOnAnOlderOneIsRefusedSoTwoAdminsCannotUndoEachOther() {
        RuleSet v1 = app.rules.current();
        RuleBook.Draft first = new RuleBook.Draft(1, null, "Higher commission", v1.pricing(), v1.slots(),
                v1.cancellation(), new PartnerRules(25), null);
        RuleBook.Draft second = new RuleBook.Draft(1, null, "Longer to accept", v1.pricing(), v1.slots(),
                v1.cancellation(), new PartnerRules(20, 30), null);

        assertThat(app.rules.publish(admin, first).version()).isEqualTo(2);
        assertThatThrownBy(() -> app.rules.publish(admin, second))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Version 2 was published after you started. Reload to see it, then make your change again");
        assertThat(app.rules.current().partner().commissionPercent()).isEqualTo(25);
        assertThat(app.rules.publish(admin, new RuleBook.Draft(null, null, "Script", v1.pricing(), v1.slots(),
                v1.cancellation(), new PartnerRules(20, 30), null)).version()).isEqualTo(3); // no base: no check
    }

    @Test
    void aQuoteMatchesWhatBookingCharges() {
        QuoteService.Quote quote = app.quotes.quote(asha.id(), Skill.CLEANING, ist("2027-01-05T10:00"), 90,
                new BigDecimal("20"));

        assertThat(quote.price().total()).isEqualByComparingTo("470.00");
        assertThat(quote.arriveBy()).isEqualTo(ist("2027-01-05T10:30"));
        assertThat(quote.refunds()).extracting(step -> step.refund()).containsExactly(
                new BigDecimal("470.00"), new BigDecimal("245.00"));
        assertThat(bookAndPay("2027-01-05T10:00", "2027-01-05T11:30", "20").soleOccurrence().price())
                .isEqualByComparingTo(quote.price().total());
        assertThatThrownBy(() -> app.quotes.quote(asha.id(), Skill.CLEANING, ist("2027-01-05T10:00"), 45, null))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void daySlotsFollowTheGridLengthAndSurcharges() {
        DaySlotService.DaySlots saturday = app.daySlots.openSlots(asha.id(), Skill.CLEANING, LocalDate.of(2027, 1, 9), 90);

        assertThat(saturday.price()).isEqualByComparingTo("450.00");
        TimeSlot first = saturday.slots().get(0);
        assertThat(first).isEqualTo(TimeSlot.of(ist("2027-01-09T08:00"), ist("2027-01-09T09:30")));
        assertThat(saturday.surcharge(first)).isPresent();
        assertThat(saturday.slots().get(saturday.slots().size() - 1).end()).isEqualTo(ist("2027-01-09T19:30"));
        assertThat(saturday.surcharge(saturday.slots().get(saturday.slots().size() - 1))).isEmpty();
    }
}
