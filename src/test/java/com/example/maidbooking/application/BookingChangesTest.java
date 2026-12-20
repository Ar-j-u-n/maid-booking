package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.infrastructure.persistence.InMemoryBookingChangeStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Changing a booking after it is made. Now = Mon 4 Jan 2027 09:00 IST. Asha's visit is Tue 5 Jan 10:00-11:00 (₹300,
 * no busy-time charge), paid by UPI and accepted. The starting rules charge ₹20 (GST inside) on weekend mornings
 * from 08:00 to 11:00; Asha works Monday to Saturday, 08:00 to 20:00.
 */
class BookingChangesTest {

    private static final Map<String, String> UPI = Map.of("vpa", "maidondemand.demo@okbank");

    private final TestApp app = new TestApp();
    private final List<String> told = new ArrayList<>();
    private final InMemoryBookingChangeStore store = app.changeStore;
    private final BookingChanges changes = new BookingChanges(new BookingChanges.Parts(app.bookings, app.maids,
            app.payments, app.paymentGateway, app.paymentService == null ? null : methods(), app.ledger,
            app.availability, app.dispatcher, app.bookingService, app.paymentService, app.rules, app.locks, store,
            new InMemoryIdempotencyStore<>(), new InMemoryIdempotencyStore<>(), new AuditTrail(app.auditLog, app.clock),
            BookingChangeRules.standard(), booking -> told.add(booking.id()), app.clock, Fixtures.IST));
    private final Maid asha = app.add(maid().name("Asha").build());
    private final Booking booking = accepted(app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T11:00"), "pay-1");

    private static com.example.maidbooking.domain.payment.PaymentMethodStrategies methods() {
        return new com.example.maidbooking.domain.payment.PaymentMethodStrategies(List.of(
                new com.example.maidbooking.domain.payment.CardPaymentStrategy(),
                new com.example.maidbooking.domain.payment.UpiPaymentStrategy(),
                new com.example.maidbooking.domain.payment.BalancePaymentStrategy()));
    }

    private Booking accepted(Booking made, String key) {
        app.payUpi(made, null, key);
        app.partnerJobs.accept(made.id());
        return app.reload(made);
    }

    private BookingOccurrence visit(Booking b) {
        return app.reload(b).occurrences().get(0);
    }

    private List<PaymentRecord> payments(Booking b) {
        return app.payments.findByBookingId(b.id());
    }

    private Booking move(String to, PaymentMethod method, String key) {
        return changes.reschedules().reschedule(new RescheduleService.Command(booking.id(), visit(booking).id(),
                ist(to), method, method == PaymentMethod.UPI ? UPI : null), new IdempotencyKey(key)).value();
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo(code));
    }

    @Nested
    class Rescheduling {

        @Test
        void movesToAFreeTimeWithTheSameProfessionalWhoKeepsIt() {
            RescheduleService.Times times = changes.reschedules().times(booking.id(), visit(booking).id());
            List<Instant> offered = times.days().stream().flatMap(d -> d.periods().stream())
                    .flatMap(p -> p.slots().stream()).map(CartService.SlotView::start).toList();
            assertThat(offered).contains(ist("2027-01-05T14:00")).doesNotContain(ist("2027-01-05T10:00"));

            RescheduleService.Quote quote = changes.reschedules().quote(booking.id(), visit(booking).id(),
                    ist("2027-01-05T14:00"));
            assertThat(quote.sameProfessional()).isTrue();
            assertThat(quote.differenceLabel()).isEqualTo("Same price");

            Booking moved = move("2027-01-05T14:00", null, "move-1");

            assertThat(moved.occurrences().get(0).slot()).isEqualTo(Fixtures.slot("2027-01-05T14:00", "2027-01-05T15:00"));
            assertThat(moved.maidId()).isEqualTo(asha.id());
            assertThat(moved.partnerDecision()).isEqualTo(PartnerDecision.ACCEPTED);
            assertThat(moved.occurrences().get(0).price()).isEqualByComparingTo("300.00");
            assertThat(payments(booking)).singleElement().satisfies(p -> assertThat(p.status())
                    .isEqualTo(PaymentStatus.SUCCEEDED));
            // the old time is free again for others
            assertThat(app.availability.isAvailable(asha, Fixtures.slot("2027-01-05T10:00", "2027-01-05T11:00"))).isTrue();
        }

        @Test
        void aRepeatWithTheSameKeyMovesNothingTwice() {
            move("2027-01-05T14:00", null, "move-1");
            var again = changes.reschedules().reschedule(new RescheduleService.Command(booking.id(),
                    visit(booking).id(), ist("2027-01-05T14:00"), null, null), new IdempotencyKey("move-1"));

            assertThat(again.replayed()).isTrue();
            assertThat(store.reschedulesOf(booking.id())).hasSize(1);
        }

        @Test
        void aBusyTimeCostsItsChargeAndAQuieterOneGivesItBackToMoney() {
            assertThatThrownBy(() -> move("2027-01-09T09:00", null, "move-1"))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(((ValidationException) e).fieldErrors()).containsKey("method"));

            Booking busy = move("2027-01-09T09:00", PaymentMethod.UPI, "move-2");

            assertThat(busy.occurrences().get(0).price()).isEqualByComparingTo("320.00");
            assertThat(busy.occurrences().get(0).surcharge()).isEqualByComparingTo("20.00");
            List<PaymentRecord> paid = payments(booking);
            assertThat(paid).extracting(PaymentRecord::status)
                    .containsExactlyInAnyOrder(PaymentStatus.REFUNDED, PaymentStatus.SUCCEEDED);
            assertThat(paid).filteredOn(p -> p.status() == PaymentStatus.SUCCEEDED).singleElement()
                    .satisfies(p -> assertThat(p.amount()).isEqualByComparingTo("320.00"));

            Booking quiet = move("2027-01-05T14:00", null, "move-3");

            assertThat(quiet.occurrences().get(0).price()).isEqualByComparingTo("300.00");
            assertThat(payments(booking)).filteredOn(p -> p.status() == PaymentStatus.SUCCEEDED).singleElement()
                    .satisfies(p -> {
                        assertThat(p.method()).isEqualTo(PaymentMethod.BALANCE);
                        assertThat(p.amount()).isEqualByComparingTo("300.00");
                    });
            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("20.00");
            // the professional is paid on what was kept: ₹300
            assertThat(app.partnerJobs.jobs(asha.id()).get(0).kept()).isEqualByComparingTo("300.00");
        }

        @Test
        void whenTheProfessionalIsBusyTheOnlyVisitGoesToSomeoneElseWhoIsAskedAfresh() {
            Maid bela = app.add(maid().name("Bela").build());
            accepted(app.bookScheduled(asha, "2027-01-05T14:00", "2027-01-05T15:00"), "pay-2");

            RescheduleService.Quote quote = changes.reschedules().quote(booking.id(), visit(booking).id(),
                    ist("2027-01-05T14:00"));
            assertThat(quote.sameProfessional()).isFalse();
            assertThat(quote.note()).contains("Bela");

            Booking moved = move("2027-01-05T14:00", null, "move-1");

            assertThat(moved.maidId()).isEqualTo(bela.id());
            assertThat(moved.partnerDecision()).isEqualTo(PartnerDecision.PENDING);
            assertThat(moved.dispatch().passedOver()).containsExactly(asha.id());
        }

        @Test
        void isRefusedCloseToTheStartAndAfterTwoMoves() {
            move("2027-01-05T14:00", null, "move-1");
            move("2027-01-05T16:00", null, "move-2");
            assertCode(() -> move("2027-01-05T17:00", null, "move-3"), "RESCHEDULE_LIMIT");

            app.clock.set(ist("2027-01-05T14:30"));
            RescheduleService.Check check = changes.reschedules().check(app.reload(booking), visit(booking),
                    app.clock.instant());
            assertThat(check.allowed()).isFalse();
            assertThat(check.reason()).startsWith("Visits can be moved until 2 hours before they start");
        }

        @Test
        void aTimeNotOnOfferIsAFormError() {
            assertThatThrownBy(() -> move("2027-01-05T14:20", null, "move-1"))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> move("2027-01-05T10:00", null, "move-2"))
                    .isInstanceOf(ValidationException.class);
        }
    }

    @Nested
    class OnTheWay {

        @Test
        void theCustomerSeesOnTheWayThenArrived() {
            assertCode(() -> changes.progress().onTheWay(booking.id(), visit(booking).id()), "TOO_EARLY");

            app.clock.set(ist("2027-01-05T09:00"));
            told.clear();
            VisitProgress way = changes.progress().onTheWay(booking.id(), visit(booking).id());
            assertThat(way.step()).isEqualTo(VisitProgress.Step.ON_THE_WAY);
            assertThat(told).containsExactly(booking.id());
            assertThat(changes.view(booking.id(), true).progress()).singleElement()
                    .satisfies(p -> assertThat(p.label()).isEqualTo("Your professional is on the way"));

            app.clock.set(ist("2027-01-05T09:50"));
            VisitProgress there = changes.progress().arrived(booking.id(), visit(booking).id());
            assertThat(there.step()).isEqualTo(VisitProgress.Step.ARRIVED);
            assertThat(there.onTheWayAt()).isEqualTo(ist("2027-01-05T09:00"));

            told.clear();
            assertThat(changes.progress().onTheWay(booking.id(), visit(booking).id())).isEqualTo(there);
            assertThat(told).isEmpty();
        }

        @Test
        void needsAnAcceptedPaidVisitThatHasntStarted() {
            Booking unaccepted = app.bookScheduled(asha, "2027-01-05T14:00", "2027-01-05T15:00");
            app.payUpi(unaccepted, null, "pay-2");
            app.clock.set(ist("2027-01-05T13:00"));
            assertCode(() -> changes.progress().onTheWay(unaccepted.id(), visit(unaccepted).id()), "NOT_ACCEPTED");

            app.clock.set(ist("2027-01-05T10:00"));
            app.partnerJobs.startVisit(booking.id(), visit(booking).id(), booking.startCode());
            assertCode(() -> changes.progress().arrived(booking.id(), visit(booking).id()), "VISIT_STARTED");
        }

        @Test
        void aProfessionalAtTheDoorCanStartEarlyAndTheSlotStaysAsBooked() {
            app.clock.set(ist("2027-01-05T09:00")); // an hour before the 10:00 slot
            changes.progress().arrived(booking.id(), visit(booking).id());

            Booking started = app.partnerJobs.startVisit(booking.id(), visit(booking).id(), booking.startCode());

            assertThat(visit(started).visitStatus()).isEqualTo(VisitStatus.IN_PROGRESS);
            assertThat(visit(started).startedAt()).isEqualTo(ist("2027-01-05T09:00"));
            assertThat(visit(started).slot()).isEqualTo(visit(booking).slot());
        }

        @Test
        void onTheWayAloneStillWaitsForTheUsualWindow() {
            app.clock.set(ist("2027-01-05T09:00"));
            changes.progress().onTheWay(booking.id(), visit(booking).id());

            assertCode(() -> app.partnerJobs.startVisit(booking.id(), visit(booking).id(), booking.startCode()),
                    "TOO_EARLY");
        }

        @Test
        void anArrivalBySomeoneTheBookingWasTakenFromDoesNotCount() {
            app.clock.set(ist("2027-01-05T09:00"));
            store.save(VisitProgress.none(visit(booking).id(), booking.id(), "an-earlier-professional")
                    .arrived(ist("2027-01-05T09:00")));

            assertCode(() -> app.partnerJobs.startVisit(booking.id(), visit(booking).id(), booking.startCode()),
                    "TOO_EARLY");
        }
    }

    @Nested
    class MoreTime {

        private Extension ask(int minutes, String key) {
            return changes.extensions().request(new ExtensionService.Command(booking.id(), visit(booking).id(),
                    minutes, PaymentMethod.UPI, UPI), new IdempotencyKey(key)).value();
        }

        private void started() {
            app.clock.set(ist("2027-01-05T10:00"));
            app.partnerJobs.startVisit(booking.id(), visit(booking).id(), booking.startCode());
        }

        @Test
        void isPaidWhenAskedAndAddedToTheVisitAndThePayoutWhenAccepted() {
            assertThat(changes.view(booking.id(), true).extension()).isNull();
            started();
            assertThat(changes.view(booking.id(), true).extension().options())
                    .extracting(ExtensionService.Option::minutes).containsExactly(30, 60);

            Extension asked = ask(30, "more-1");

            assertThat(asked.status()).isEqualTo(Extension.Status.PENDING);
            assertThat(asked.amount()).isEqualByComparingTo("103.95"); // ₹99 + 5% GST
            assertThat(changes.view(booking.id(), true).extension().allowed()).isFalse();
            assertThat(changes.view(booking.id(), false).extension().latest().id()).isEqualTo(asked.id());

            Extension accepted = changes.extensions().accept(booking.id(), asked.id());

            assertThat(accepted.status()).isEqualTo(Extension.Status.ACCEPTED);
            BookingOccurrence longer = visit(booking);
            assertThat(longer.slot().end()).isEqualTo(ist("2027-01-05T11:30"));
            assertThat(longer.price()).isEqualByComparingTo("403.95");
            Job job = app.partnerJobs.jobs(asha.id()).get(0);
            assertThat(job.amountPaid()).isEqualByComparingTo("403.95");
            assertThat(job.payout()).isEqualByComparingTo("323.16"); // 80% of ₹403.95
        }

        @Test
        void aRepeatChargesOnceAndASecondRequestWaitsForTheFirst() {
            started();
            Extension asked = ask(30, "more-1");
            Extension again = changes.extensions().request(new ExtensionService.Command(booking.id(),
                    visit(booking).id(), 30, PaymentMethod.UPI, UPI), new IdempotencyKey("more-1")).value();

            assertThat(again.id()).isEqualTo(asked.id());
            assertCode(() -> ask(60, "more-2"), "EXTENSION_UNAVAILABLE");
            assertThat(payments(booking)).hasSize(2);
        }

        @Test
        void aDeclineOrNoAnswerInTimeRefundsInFull() {
            started();
            Extension declined = changes.extensions().decline(booking.id(), ask(30, "more-1").id());
            assertThat(declined.status()).isEqualTo(Extension.Status.DECLINED);
            assertThat(app.payments.findById(declined.paymentId()).orElseThrow().status())
                    .isEqualTo(PaymentStatus.REFUNDED);

            Extension late = ask(60, "more-2");
            app.clock.advance(Duration.ofMinutes(11));
            assertThat(changes.extensions().lapseStale()).extracting(Extension::status)
                    .containsExactly(Extension.Status.LAPSED);
            assertThat(app.payments.findById(late.paymentId()).orElseThrow().status())
                    .isEqualTo(PaymentStatus.REFUNDED);
            assertCode(() -> changes.extensions().accept(booking.id(), late.id()), "EXTENSION_ANSWERED");
            assertThat(visit(booking).slot().end()).isEqualTo(ist("2027-01-05T11:00"));
        }

        @Test
        void isntOfferedWhenTheProfessionalHasAnotherVisitStraightAfter() {
            accepted(app.bookScheduled(asha, "2027-01-05T11:00", "2027-01-05T12:00"), "pay-2");
            started();

            BookingChanges.ExtensionView view = changes.view(booking.id(), true).extension();

            assertThat(view.allowed()).isFalse();
            assertThat(view.reason()).isEqualTo("Your professional has another visit straight after this one.");
        }
    }

    @Nested
    class CouldntServe {

        private Recovery withdrawn() {
            app.partnerJobs.giveUp(booking.id(), asha.id()); // nobody else cleans
            return changes.recoveries().latest(booking.id()).orElseThrow();
        }

        @Test
        void theMoneyIsHeldUntilTheCustomerChoosesAndARefundSendsItBack() {
            Recovery recovery = withdrawn();

            assertThat(recovery.isOpen()).isTrue();
            assertThat(recovery.cause()).isEqualTo(Recovery.Cause.PROFESSIONAL_GAVE_UP);
            assertThat(recovery.amount()).isEqualByComparingTo("300.00");
            assertThat(app.reload(booking).status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(payments(booking)).singleElement().satisfies(p -> assertThat(p.status())
                    .isEqualTo(PaymentStatus.SUCCEEDED));
            assertThat(changes.view(booking.id(), true).recovery().choices()).hasSize(3);

            Recovery refunded = changes.recoveries().choose(booking.id(), Recovery.Choice.REFUND, null);

            assertThat(refunded.choice()).isEqualTo(Recovery.Choice.REFUND);
            assertThat(payments(booking)).singleElement().satisfies(p -> {
                assertThat(p.status()).isEqualTo(PaymentStatus.REFUNDED);
                assertThat(p.refundedTo()).isEqualTo(RefundDestination.ORIGINAL);
            });
            assertThat(changes.recoveries().choose(booking.id(), Recovery.Choice.REFUND, null)).isEqualTo(refunded);
            assertCode(() -> changes.recoveries().choose(booking.id(), Recovery.Choice.CREDITS, null),
                    "RECOVERY_SETTLED");
        }

        @Test
        void moneyComesWithATenPercentBonus() {
            withdrawn();

            changes.recoveries().choose(booking.id(), Recovery.Choice.CREDITS, null);

            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("300.00");
            assertThat(app.ledger.wallet("cust-1").bonus()).isEqualByComparingTo("30.00");
            assertThat(app.ledgerEntries.findByAccount("cust-1")).anySatisfy(e -> {
                assertThat(e.type()).isEqualTo(EntryType.GOODWILL);
                assertThat(e.bucket()).isEqualTo(Bucket.BONUS);
                assertThat(e.expiresAt()).isNotNull();
            });
        }

        @Test
        void aNewTimeIsBookedWithWhoeverIsFreeAndPaidWithTheMoneyAlreadyPaid() {
            withdrawn();
            Maid bela = app.add(maid().name("Bela").build());
            assertThat(changes.recoveries().times(booking.id()).days()).isNotEmpty();

            Recovery chosen = changes.recoveries().choose(booking.id(), Recovery.Choice.NEW_TIME,
                    ist("2027-01-06T10:00"));

            Booking again = app.reload(app.bookings.findById(chosen.newBookingId()).orElseThrow());
            assertThat(again.maidId()).isEqualTo(bela.id());
            assertThat(again.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(again.occurrences().get(0).slot().start()).isEqualTo(ist("2027-01-06T10:00"));
            assertThat(again.occurrences().get(0).price()).isEqualByComparingTo("300.00");
            assertThat(payments(again)).singleElement().satisfies(p -> assertThat(p.method())
                    .isEqualTo(PaymentMethod.BALANCE));
            assertThat(app.ledger.wallet("cust-1").cash()).isEqualByComparingTo("0.00");
            assertThat(payments(booking)).singleElement().satisfies(p -> assertThat(p.refundedTo())
                    .isEqualTo(RefundDestination.BALANCE));
        }

        @Test
        void anAdminCancellingForTheCompanyLetsTheCustomerChooseToo() {
            Principal admin = new Principal("admin-1", Role.ADMIN, null, "s");
            assertThatThrownBy(() -> changes.recoveries().cancelForCompany(admin, booking.id(), " "))
                    .isInstanceOf(ValidationException.class);

            RecoveryService.CompanyCancellation result = changes.recoveries().cancelForCompany(admin, booking.id(),
                    "Flooding in the area");

            assertThat(result.booking().status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(result.recovery().cause()).isEqualTo(Recovery.Cause.COMPANY_CANCELLED);
            assertThat(app.gateway.refundsExecuted()).isZero();
            assertCode(() -> changes.recoveries().cancelForCompany(admin, booking.id(), "Again"), "NOTHING_TO_CANCEL");
        }

        @Test
        void notChosenInThreeDaysItIsRefunded() {
            withdrawn();
            app.clock.advance(Duration.ofDays(2));
            assertThat(changes.recoveries().settleOverdue()).isEmpty();

            app.clock.advance(Duration.ofDays(1));
            assertThat(changes.recoveries().settleOverdue()).extracting(Recovery::choice)
                    .containsExactly(Recovery.Choice.REFUND);
            assertThat(payments(booking).get(0).status()).isEqualTo(PaymentStatus.REFUNDED);
        }

        @Test
        void anUnpaidBookingHasNothingToChoose() {
            Booking unpaid = app.bookScheduled(asha, "2027-01-05T14:00", "2027-01-05T15:00");
            changes.recoveries().cancelForCompany(new Principal("admin-1", Role.ADMIN, null, "s"), unpaid.id(),
                    "Test");
            assertThat(changes.recoveries().latest(unpaid.id())).isEmpty();
            assertThat(app.reload(unpaid).occurrences().get(0).status()).isEqualTo(OccurrenceStatus.CANCELLED);
        }
    }
}
