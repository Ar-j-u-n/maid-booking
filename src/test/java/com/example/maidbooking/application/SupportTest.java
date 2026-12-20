package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.support.CaseStatus;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemorySupportCaseRepository;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Reports about visits. Now = Mon 4 Jan 2027 09:00 IST; the visit is Tue 5 Jan 10:00-12:00 (₹600, paid by UPI);
 * the professional has 30 minutes to arrive; problems can be reported until 24 hours after the visit.
 */
class SupportTest {

    private final TestApp app = new TestApp();
    private final InMemorySupportCaseRepository cases = new InMemorySupportCaseRepository();
    private final SupportService support = new SupportService(app.bookings, app.payments, app.paymentGateway,
            app.ledger, cases, new InMemoryAccountRepository(), app.maids, app.catalogue, app.rules, app.locks,
            new AuditTrail(app.auditLog, app.clock), app.clock, Fixtures.IST, SupportPolicy.standard());
    private final Maid asha = app.add(maid().build());
    private final Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");
    private final String visit = booking.soleOccurrence().id();
    private final Principal customer = new Principal("cust-1", Role.CUSTOMER, null, "s-1");
    private final Principal admin = new Principal("admin-1", Role.ADMIN, null, "s-2");

    private Booking paidAndAccepted() {
        app.payUpi(booking, null, "pay-1");
        return app.partnerJobs.accept(booking.id());
    }

    /** Paid, accepted, started at 10:00 and marked done at 12:00. */
    private void visitDone() {
        paidAndAccepted();
        app.clock.set(ist("2027-01-05T10:00"));
        app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
        app.clock.set(ist("2027-01-05T12:00"));
        app.partnerJobs.completeVisit(booking.id(), visit);
    }

    private SupportCase report(SupportKind kind, String description) {
        return report(kind, description, null, RefundDestination.ORIGINAL, null);
    }

    private SupportCase report(SupportKind kind, String description, BigDecimal claim, RefundDestination to,
                               String key) {
        return support.report(customer, new SupportService.Report(booking.id(), null, kind, description, claim, to),
                key).value().supportCase();
    }

    private PaymentRecord payment() {
        return app.payments.findByBookingId(booking.id()).get(0);
    }

    private List<SupportKind> optionsNow() {
        return support.forBooking(customer, booking.id()).visits().stream()
                .flatMap(v -> v.options().stream()).toList();
    }

    private static void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo(code));
    }

    @Nested
    class InstantRefunds {

        @Test
        void aProfessionalWhoDidntComeIsReportedOnceTheArrivalWindowHasPassedAndRefundedInFullAtOnce() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T10:29"));
            assertThat(optionsNow()).isEmpty();
            assertConflict(() -> report(SupportKind.NO_SHOW, null), "NOT_REPORTABLE");

            app.clock.set(ist("2027-01-05T10:31"));
            assertThat(optionsNow()).containsExactly(SupportKind.NO_SHOW);
            SupportCase report = report(SupportKind.NO_SHOW, null);

            assertThat(report.status()).isEqualTo(CaseStatus.RESOLVED);
            assertThat(report.resolution().automatic()).isTrue();
            assertThat(report.resolution().amount()).isEqualByComparingTo("600.00");
            assertThat(payment().status()).isEqualTo(PaymentStatus.REFUNDED);
            assertThat(app.gateway.refundsExecuted()).isEqualTo(1);
            assertThat(app.reload(booking).soleOccurrence().status()).isEqualTo(OccurrenceStatus.CANCELLED);
            // The professional is paid nothing for a visit they didn't come to.
            assertThat(app.partnerJobs.jobs(asha.id())).allSatisfy(job ->
                    assertThat(job.kept()).isEqualByComparingTo("0"));
        }

        @Test
        void otherWorkOrAnUnfinishedVisitIsRefundedAtOnceToMoneyIfAskedAndTheProfessionalKeepsNothing() {
            visitDone();
            SupportCase report = report(SupportKind.NOT_FINISHED, "Left after half an hour, the kitchen wasn't done.",
                    null, RefundDestination.BALANCE, null);

            assertThat(report.status()).isEqualTo(CaseStatus.RESOLVED);
            assertThat(report.resolution().refundTo()).isEqualTo(RefundDestination.BALANCE);
            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("600.00");
            assertThat(app.gateway.refundsExecuted()).isZero();
            assertThat(app.ledger.entry("cust-1", "refund:refund-" + payment().id()))
                    .hasValueSatisfying(e -> assertThat(e.note()).isEqualTo("Refund after your report"));
            assertThat(app.partnerJobs.jobs(asha.id()).get(0).kept()).isEqualByComparingTo("0");
        }

        @Test
        void afterTwoInstantRefundsInNinetyDaysTheNextOneWaitsForTheSupportTeam() {
            paidAndAccepted();
            for (int i = 0; i < 2; i++) {
                Booking other = app.bookScheduled(asha, "2027-01-04T1" + (3 + 2 * i) + ":00",
                        "2027-01-04T1" + (4 + 2 * i) + ":00");
                app.payUpi(other, null, "pay-other-" + i);
                app.clock.set(other.soleOccurrence().slot().start().plusSeconds(31 * 60));
                support.report(customer, new SupportService.Report(other.id(), null, SupportKind.NO_SHOW, null, null,
                        null), null);
            }
            app.clock.set(ist("2027-01-05T10:31"));
            assertThat(support.forBooking(customer, booking.id()).instantRefunds()).isFalse();

            SupportCase third = report(SupportKind.NO_SHOW, null);

            assertThat(third.status()).isEqualTo(CaseStatus.OPEN);
            assertThat(payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        }
    }

    @Nested
    class Reporting {

        @Test
        void aComplaintCanBeMadeOnlyAfterTheVisitAndUntil24HoursAfterItEnds() {
            paidAndAccepted();
            app.clock.set(ist("2027-01-05T10:00"));
            app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
            assertThat(optionsNow()).containsExactly(SupportKind.DIFFERENT_WORK, SupportKind.NOT_FINISHED,
                    SupportKind.DAMAGE);
            assertConflict(() -> report(SupportKind.QUALITY, "The floors were still dirty."), "NOT_REPORTABLE");

            app.clock.set(ist("2027-01-05T12:00"));
            app.partnerJobs.completeVisit(booking.id(), visit);
            assertThat(optionsNow()).contains(SupportKind.QUALITY);

            app.clock.set(ist("2027-01-06T12:01"));
            assertThat(optionsNow()).isEmpty();
            assertConflict(() -> report(SupportKind.QUALITY, "The floors were still dirty."), "TOO_LATE_TO_REPORT");
        }

        @Test
        void aComplaintWaitsForTheSupportTeamAndAVisitIsReportedOnceButCanHaveADamageClaimToo() {
            visitDone();
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");

            assertThat(complaint.status()).isEqualTo(CaseStatus.OPEN);
            assertThat(payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertConflict(() -> report(SupportKind.NOT_FINISHED, "Left early as well."), "ALREADY_REPORTED");
            assertThat(optionsNow()).containsExactly(SupportKind.DAMAGE);
        }

        @Test
        void sayingWhatHappenedIsNeededAndADamageClaimIsWithinTheCover() {
            visitDone();
            assertThatThrownBy(() -> report(SupportKind.QUALITY, "bad"))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.fieldErrors()).containsKey("description"));
            assertThatThrownBy(() -> report(SupportKind.DAMAGE, "A vase was broken in the hall.",
                    new BigDecimal("6001"), null, null))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.fieldErrors()).containsKey("claimAmount"));
        }

        @Test
        void theSameKeyGivesTheSameReportBackAndAnotherReportWithItIsRefused() {
            visitDone();
            SupportCase first = report(SupportKind.QUALITY, "The bathroom wasn't cleaned.", null, null, "k-1");
            var again = support.report(customer, new SupportService.Report(booking.id(), null, SupportKind.QUALITY,
                    "The bathroom wasn't cleaned.", null, null), "k-1");

            assertThat(again.replayed()).isTrue();
            assertThat(again.value().supportCase().id()).isEqualTo(first.id());
            assertConflict(() -> report(SupportKind.DAMAGE, "A vase was broken.", BigDecimal.TEN, null, "k-1"),
                    "IDEMPOTENCY_CONFLICT");
            assertThat(cases.findAll()).hasSize(1);
        }

        @Test
        void onlyTheBookingsCustomerCanReportOrReadIt() {
            visitDone();
            Principal stranger = new Principal("cust-2", Role.CUSTOMER, null, "s-3");
            assertThatThrownBy(() -> support.forBooking(stranger, booking.id()))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> support.report(stranger, new SupportService.Report(booking.id(), null,
                    SupportKind.QUALITY, "Not mine but complaining.", null, null), null))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> support.all(customer, null)).isInstanceOf(ForbiddenException.class);
        }
    }

    @Nested
    class TheSupportTeam {

        @Test
        void aPartRefundGoesBackThroughThePaymentAndComesOffWhatTheProfessionalKeeps() {
            visitDone();
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");

            var decided = support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.REFUND,
                    new BigDecimal("200"), null, "Sorry about the bathroom."));

            SupportCase settled = decided.view().supportCase();
            assertThat(settled.status()).isEqualTo(CaseStatus.RESOLVED);
            assertThat(settled.resolution().resolvedBy()).isEqualTo("admin-1");
            assertThat(payment().refundedAmount()).isEqualByComparingTo("200.00");
            assertThat(decided.refundable()).isEqualByComparingTo("0");
            assertThat(app.partnerJobs.jobs(asha.id()).get(0).kept()).isEqualByComparingTo("400.00");
            assertConflict(() -> support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.CREDITS,
                    BigDecimal.TEN, null, null)), "CASE_CLOSED");
            assertThat(app.auditLog.recent(10, booking.id(), "admin-1"))
                    .anySatisfy(e -> assertThat(e.action()).isEqualTo("SUPPORT_SETTLED"));
        }

        @Test
        void aFullRefundOfAnExtendedVisitGivesBackTheExtraTimeToo() {
            visitDone();
            PaymentRecord visit = payment();
            // More time was bought during the visit: a second payment on the same visit.
            PaymentRecord extra = app.payments.save(PaymentRecord.succeeded(booking.id(), visit.occurrenceId(),
                    PaymentMethod.UPI, new BigDecimal("104.00"), "ext-ref", new IdempotencyKey("extend-1"),
                    visit.createdAt().plusSeconds(3600)));
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");

            var decided = support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.REFUND,
                    null, RefundDestination.BALANCE, null));

            assertThat(decided.view().supportCase().resolution().amount())
                    .isEqualByComparingTo(visit.amount().add(extra.amount()));
            assertThat(app.payments.findByBookingId(booking.id()))
                    .allSatisfy(p -> assertThat(p.status()).isEqualTo(PaymentStatus.REFUNDED));
            assertThat(decided.refundable()).isEqualByComparingTo("0");
        }

        @Test
        void creditsAndARepeatVisitArePaidByThePlatformIntoMoney() {
            visitDone();
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");
            support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.REPEAT_VISIT, null, null, null));

            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("600.00");
            assertThat(payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(app.partnerJobs.jobs(asha.id()).get(0).kept()).isEqualByComparingTo("600.00");
            assertThat(support.mine(customer).refunds()).singleElement().satisfies(line -> {
                assertThat(line.reason()).isEqualTo(SupportService.RefundReason.CREDITS);
                assertThat(line.to()).isEqualTo(RefundDestination.BALANCE);
                assertThat(line.arrived()).isTrue();
            });
        }

        @Test
        void damageIsPaidFromTheCoverAndOnlyForDamageClaims() {
            visitDone();
            SupportCase claim = report(SupportKind.DAMAGE, "A glass vase was broken in the hall.",
                    new BigDecimal("2500"), null, null);
            assertThatThrownBy(() -> support.decide(admin, claim.id(), new SupportService.Decision(Outcome.REFUND,
                    null, null, null))).isInstanceOf(ValidationException.class);

            var decided = support.decide(admin, claim.id(), new SupportService.Decision(Outcome.DAMAGE_COVER, null,
                    null, null));

            assertThat(decided.view().supportCase().resolution().amount()).isEqualByComparingTo("2500.00");
            assertThat(decided.damageLeft()).isEqualByComparingTo("3500.00");
            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("2500.00");
        }

        @Test
        void turningAReportDownNeedsAReasonAndMovesNoMoney() {
            visitDone();
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");
            assertThatThrownBy(() -> support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.NONE,
                    null, null, " "))).isInstanceOfSatisfying(ValidationException.class,
                    e -> assertThat(e.fieldErrors()).containsKey("note"));

            var decided = support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.NONE, null, null,
                    "The professional's photos show it was cleaned."));

            assertThat(decided.view().supportCase().status()).isEqualTo(CaseStatus.REJECTED);
            assertThat(payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("0");
        }

        @Test
        void theQueueShowsOpenReportsFirst() {
            visitDone();
            SupportCase damage = report(SupportKind.DAMAGE, "A glass vase was broken in the hall.", BigDecimal.TEN,
                    null, null);
            app.clock.set(ist("2027-01-05T13:00"));
            SupportCase complaint = report(SupportKind.QUALITY, "The bathroom wasn't cleaned at all.");
            support.decide(admin, complaint.id(), new SupportService.Decision(Outcome.CREDITS, new BigDecimal("50"),
                    null, null));

            assertThat(support.all(admin, null)).extracting(c -> c.view().supportCase().id())
                    .containsExactly(damage.id(), complaint.id());
            assertThat(support.all(admin, CaseStatus.OPEN)).hasSize(1);
        }
    }

    @Nested
    class RefundStatus {

        @Test
        void aCancelledVisitsRefundIsListedWithWhenItArrives() {
            app.payUpi(booking, null, "pay-1");
            app.cancel(booking, null, null);

            var lines = support.mine(customer).refunds();

            assertThat(lines).singleElement().satisfies(line -> {
                assertThat(line.reason()).isEqualTo(SupportService.RefundReason.CANCELLED);
                assertThat(line.to()).isEqualTo(RefundDestination.ORIGINAL);
                assertThat(line.amount()).isEqualByComparingTo("600.00");
                assertThat(line.expectedBy()).isEqualTo(Fixtures.NOW.plusSeconds(7 * 24 * 3600));
                assertThat(line.arrived()).isFalse();
            });
            app.clock.set(Fixtures.NOW.plusSeconds(8 * 24 * 3600));
            assertThat(support.mine(customer).refunds().get(0).arrived()).isTrue();
        }

        @Test
        void aDamageClaimOnACouponBookingIsNotCovered() {
            Booking couponBooking = app.bookings.save(new Booking(booking.id(), booking.maidId(), booking.customerId(),
                    booking.type(), booking.service(), booking.createdAt(), booking.holdExpiresAt(),
                    booking.customer(), List.of(new com.example.maidbooking.domain.booking.BookingOccurrence(
                            visit, booking.soleOccurrence().slot(), booking.soleOccurrence().price(),
                            booking.soleOccurrence().status(), booking.soleOccurrence().visitStatus(), null, null,
                            null, null, null, new Discount(Discount.Kind.COUPON, "WELCOME50", "Coupon WELCOME50",
                            new BigDecimal("100")))),
                    booking.partnerDecision(), booking.startCode(), booking.ruleVersion(), booking.tasks()));
            assertThat(couponBooking.soleOccurrence().discount()).isNotNull();
            visitDone();

            assertThat(optionsNow()).doesNotContain(SupportKind.DAMAGE);
            assertConflict(() -> report(SupportKind.DAMAGE, "A glass vase was broken in the hall.", BigDecimal.TEN,
                    null, null), "DAMAGE_NOT_COVERED");
        }
    }
}
