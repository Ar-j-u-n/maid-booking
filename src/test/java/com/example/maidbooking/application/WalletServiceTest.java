package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Wallet;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Now = Mon 4 Jan 2027 09:00 IST. Asha charges 300 an hour; the usual visit is Tue 10:00-12:00 (600.00). */
class WalletServiceTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());
    private final Principal admin = new Principal("acc-admin", Role.ADMIN, null, "s-1");

    private Wallet topUp(String account, String amount, String key) {
        return app.wallets.topUp(account, new BigDecimal(amount), PaymentMethod.UPI, Map.of("vpa", "priya@okbank"),
                new IdempotencyKey(key)).value();
    }

    private Booking book(String customer, String from, String to) {
        return app.bookingService.book(BookingRequest.scheduled(asha.id(), customer, Skill.CLEANING, ist(from), ist(to)));
    }

    private PaymentRecord payFromBalance(Booking booking, String key) {
        return app.paymentService.pay(new PayCommand(booking.id(), null, PaymentMethod.BALANCE, Map.of(),
                new IdempotencyKey(key))).payment();
    }

    @Nested
    class TopUps {

        @Test
        void aTopUpAddsCashAndTheBonusOnce() {
            Wallet wallet = topUp("cust-1", "500", "top-1");

            assertThat(wallet.cash()).isEqualByComparingTo("500.00");
            assertThat(wallet.bonus()).isEqualByComparingTo("25.00");
            assertThat(wallet.nextExpiry().at()).isEqualTo(app.clock.instant().plus(Duration.ofDays(15)));
            assertThat(wallet.entries()).extracting(LedgerEntry::type)
                    .containsExactlyInAnyOrder(EntryType.TOP_UP, EntryType.TOP_UP_BONUS);

            Idempotent<Wallet> again = app.wallets.topUp("cust-1", new BigDecimal("500"), PaymentMethod.UPI,
                    Map.of("vpa", "priya@okbank"), new IdempotencyKey("top-1"));
            assertThat(again.replayed()).isTrue();
            assertThat(again.value().total()).isEqualByComparingTo("525.00");
            assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
        }

        @Test
        void smallTopUpsGetNoBonusAndOutOfRangeOnesAreRefused() {
            assertThat(topUp("cust-1", "200", "top-1").bonus()).isEqualByComparingTo("0.00");
            assertThatThrownBy(() -> topUp("cust-1", "50", "top-2")).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> app.wallets.topUp("cust-1", new BigDecimal("500"), PaymentMethod.BALANCE, Map.of(),
                    new IdempotencyKey("top-3"))).hasMessageContaining("UPI or a card");
        }

        @Test
        void aDeclinedTopUpAddsNothing() {
            assertThatThrownBy(() -> app.wallets.topUp("cust-1", new BigDecimal("500"), PaymentMethod.UPI,
                    Map.of("vpa", "decline@okbank"), new IdempotencyKey("top-1")))
                    .isInstanceOf(ConflictException.class)
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("PAYMENT_DECLINED"));
            assertThat(app.wallets.wallet("cust-1").total()).isEqualByComparingTo("0.00");
        }
    }

    @Nested
    class PayingFromTheBalance {

        @Test
        void bonusPaysFirstThenCashAndARepeatTakesNothingMore() {
            topUp("cust-1", "1000", "top-1"); // 1000 cash + 50 bonus
            Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

            PaymentRecord payment = payFromBalance(booking, "pay-1");
            PaymentRecord again = payFromBalance(booking, "pay-1");

            assertThat(payment.status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(again.id()).isEqualTo(payment.id());
            Wallet wallet = app.wallets.wallet("cust-1");
            assertThat(wallet.bonus()).isEqualByComparingTo("0.00");
            assertThat(wallet.cash()).isEqualByComparingTo("450.00"); // 600 - 50 bonus = 550 from cash
            assertThat(app.reload(booking).soleOccurrence().status().name()).isEqualTo("CONFIRMED");
        }

        @Test
        void notEnoughBalanceDeclinesThePaymentAndKeepsTheHold() {
            topUp("cust-1", "250", "top-1"); // 262.50 in all
            Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

            PaymentRecord payment = payFromBalance(booking, "pay-1");

            assertThat(payment.status()).isEqualTo(PaymentStatus.FAILED);
            assertThat(payment.failureReason()).contains("Not enough balance: ₹262.50 available for ₹600.00");
            assertThat(app.wallets.wallet("cust-1").total()).isEqualByComparingTo("262.50");
        }

        @Test
        void theBalanceIsAlwaysTheBookingCustomersWhateverTheClientSends() {
            topUp("someone-else", "1000", "top-1");
            Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00"); // cust-1's

            PaymentRecord payment = app.paymentService.pay(new PayCommand(booking.id(), null, PaymentMethod.BALANCE,
                    Map.of("accountId", "someone-else"), new IdempotencyKey("pay-1"))).payment();

            assertThat(payment.status()).isEqualTo(PaymentStatus.FAILED);
            assertThat(app.wallets.wallet("someone-else").total()).isEqualByComparingTo("1050.00");
        }

        @Test
        void cancellingGivesTheRefundBackToTheBalanceCashFirst() {
            topUp("cust-1", "1000", "top-1");
            Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");
            payFromBalance(booking, "pay-1");
            app.clock.advance(Duration.ofHours(14)); // 11 hours' notice: half back (300.00)

            app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            Wallet wallet = app.wallets.wallet("cust-1");
            assertThat(wallet.cash()).isEqualByComparingTo("750.00"); // 450 + 300, all to cash (cash paid 550)
            assertThat(wallet.bonus()).isEqualByComparingTo("0.00");
            PaymentRecord refunded = app.payments.findByBookingId(booking.id()).get(0);
            assertThat(refunded.refundedTo()).isEqualTo(RefundDestination.BALANCE);
            assertThat(app.gateway.refundsExecuted()).isZero();
        }

        @Test
        void aUpiPaymentCanBeRefundedToTheBalanceInstead() {
            Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");
            app.payUpi(booking, null, "pay-1");

            app.cancellationService.cancel(new CancelCommand(booking.id(), CancellationScope.SINGLE_OCCURRENCE, null,
                    RefundDestination.BALANCE));

            assertThat(app.wallets.wallet("cust-1").cash()).isEqualByComparingTo("600.00");
            assertThat(app.gateway.refundsExecuted()).isZero();
            assertThat(app.payments.findByBookingId(booking.id()).get(0).refundedTo()).isEqualTo(RefundDestination.BALANCE);
        }
    }

    @Nested
    class Referrals {

        private void completeFirstVisit(String customer) {
            Booking booking = book(customer, "2027-01-05T10:00", "2027-01-05T12:00");
            app.payUpi(booking, null, "pay-" + customer);
            app.partnerJobs.accept(booking.id());
            app.clock.set(ist("2027-01-05T10:00"));
            String visit = booking.soleOccurrence().id();
            app.partnerJobs.startVisit(booking.id(), visit, booking.startCode());
            app.partnerJobs.completeVisit(booking.id(), visit);
            app.partnerJobs.completeVisit(booking.id(), visit); // a repeat pays nothing more
        }

        @Test
        void theCodeUnlocksAfterAPaidVisitAndBothFriendsAreRewarded() {
            assertThat(app.wallets.referral("cust-1").unlocked()).isFalse();
            assertThat(app.wallets.referral("cust-1").code()).isNull();
            Booking own = app.bookScheduled(asha, "2027-01-06T10:00", "2027-01-06T11:00");
            app.payUpi(own, null, "pay-own");

            WalletService.ReferralStatus mine = app.wallets.referral("cust-1");
            assertThat(mine.unlocked()).isTrue();
            assertThat(mine.code()).matches("[A-Z2-9]{6}");
            assertThat(app.wallets.referral("cust-1").code()).isEqualTo(mine.code()); // stable

            Wallet friend = app.wallets.useReferralCode("cust-friend", " " + mine.code().toLowerCase() + " ");
            assertThat(friend.bonus()).isEqualByComparingTo("50.00");
            assertThat(app.wallets.wallet("cust-1").bonus()).isEqualByComparingTo("0.00"); // not yet

            completeFirstVisit("cust-friend");

            assertThat(app.wallets.wallet("cust-1").bonus()).isEqualByComparingTo("100.00");
            WalletService.ReferralStatus after = app.wallets.referral("cust-1");
            assertThat(after.friendsJoined()).isEqualTo(1);
            assertThat(after.friendsRewarded()).isEqualTo(1);
            assertThat(after.earned()).isEqualByComparingTo("100.00");
            assertThat(app.wallets.referral("cust-friend").joinedWith()).isEqualTo(mine.code());
        }

        @Test
        void codesAreForNewCustomersOnceAndNeverOnesOwn() {
            Booking own = app.bookScheduled(asha, "2027-01-06T10:00", "2027-01-06T11:00");
            app.payUpi(own, null, "pay-own");
            String code = app.wallets.referral("cust-1").code();

            assertThatThrownBy(() -> app.wallets.useReferralCode("cust-1", code)).hasMessageContaining("your own");
            assertThatThrownBy(() -> app.wallets.useReferralCode("cust-new", "NOSUCH")).isInstanceOf(ValidationException.class);
            app.wallets.useReferralCode("cust-new", code);
            assertThatThrownBy(() -> app.wallets.useReferralCode("cust-new", code))
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("ALREADY_REFERRED"));

            Booking theirs = book("cust-regular", "2027-01-06T14:00", "2027-01-06T15:00");
            app.payUpi(theirs, null, "pay-regular");
            assertThatThrownBy(() -> app.wallets.useReferralCode("cust-regular", code))
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("NOT_NEW_CUSTOMER"));
        }
    }

    @Nested
    class Adjustments {

        @Test
        void anAdminAdjustsWithANoteThatIsAudited() {
            Wallet wallet = app.wallets.adjust(admin, "cust-1", Bucket.CASH, new BigDecimal("120.00"), "Goodwill for a late visit");

            assertThat(wallet.cash()).isEqualByComparingTo("120.00");
            assertThat(app.auditLog.recent(10, null, null)).anySatisfy(entry -> {
                assertThat(entry.action()).isEqualTo("WALLET_ADJUSTED");
                assertThat(entry.targetId()).isEqualTo("cust-1");
            });
        }

        @Test
        void anAdjustmentCanNotTakeTheBalanceBelowZeroOrSkipTheNote() {
            assertThatThrownBy(() -> app.wallets.adjust(admin, "cust-1", Bucket.CASH, new BigDecimal("-1.00"), "Fix"))
                    .hasMessageContaining("below zero");
            assertThatThrownBy(() -> app.wallets.adjust(admin, "cust-1", Bucket.CASH, BigDecimal.TEN, ""))
                    .hasMessageContaining("Say why");
            Principal customer = new Principal("cust-1", Role.CUSTOMER, null, "s-2");
            assertThatThrownBy(() -> app.wallets.adjust(customer, "cust-1", Bucket.CASH, BigDecimal.TEN, "Mine"))
                    .isInstanceOf(ForbiddenException.class);
        }
    }
}
