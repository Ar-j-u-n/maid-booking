package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.promo.Coupon;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAddressRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Coupons, the Pass and weekly visits at checkout. The clock is Monday 4 Jan 2027, 09:00 IST; visits are on
 * Tuesday 5 Jan at 10:00 in Bengaluru. Sweeping for 30 minutes is ₹47; with the ₹5 fee of the starting rules and 5%
 * GST a visit is ₹54.60.
 */
class PromoTest {

    private static final String TUESDAY_TEN = "2027-01-05T10:00";

    private TestApp app;
    private CartService cart;
    private final Principal customer = new Principal("cust-a", Role.CUSTOMER, null, "session-a");
    private final Principal admin = new Principal("admin-1", Role.ADMIN, null, "session-admin");
    private String home;

    @BeforeEach
    void setUp() {
        app = new TestApp();
        AuditTrail audit = new AuditTrail(new InMemoryAuditLog(), app.clock);
        AddressService addresses = new AddressService(new InMemoryAddressRepository(), app.locks, audit, app.clock);
        cart = new CartService(app.catalogue, app.maids, app.availability, addresses, new InMemoryAccountRepository(),
                app.bookingService, app.rules, app.promos, app.clock, Fixtures.IST, new CartService.Limits(8, 240));
        home = addresses.add(customer, new AddressService.Details(AddressLabel.HOME, "Flat 1", null, "Indiranagar",
                null, "bengaluru", "560038", null, null)).id();
        app.add(Fixtures.maid().name("Asha").skills(Skill.CLEANING).rating(4.8).build());
    }

    private static List<CartService.Item> sweeping() {
        return List.of(new CartService.Item("sweeping-mopping", null));
    }

    private CartService.QuoteView quote(String coupon, Boolean usePass, Integer repeat) {
        return cart.quote(customer, new CartService.Ask("bengaluru", sweeping(), CartService.Mode.SCHEDULED,
                Fixtures.ist(TUESDAY_TEN), BigDecimal.ZERO, coupon, usePass, repeat));
    }

    private Booking book(String coupon, Boolean usePass, Integer repeat) {
        return cart.book(customer, new CartService.BookRequest(home, "bengaluru", sweeping(),
                CartService.Mode.SCHEDULED, Fixtures.ist(TUESDAY_TEN), BigDecimal.ZERO, null, coupon, usePass,
                repeat), null).value();
    }

    private Booking payAll(Booking booking, String key) {
        app.paymentService.pay(new PayCommand(booking.id(), null, PaymentMethod.UPI,
                Map.of("vpa", "maidondemand.demo@okbank"), new IdempotencyKey(key)));
        return app.reload(booking);
    }

    private void addCoupon(String code, Coupon.Kind kind, int amount, Integer max, int minOrder, boolean firstOnly,
                           int perCustomer) {
        app.promos.saveCoupon(admin, new PromoService.CouponDraft(code, "Test offer", null, kind, amount, max,
                minOrder, null, null, firstOnly, perCustomer, true));
    }

    @Nested
    class Coupons {

        @Test
        void aCouponComesOffTheServicesBeforeGstAndTheVisitKeepsWhatItTookOff() {
            addCoupon("HALF", Coupon.Kind.PERCENT, 50, 150, 0, false, 1);

            CartService.QuoteView quote = quote("half", null, null);

            assertThat(quote.promo().coupon()).isEqualTo("HALF");
            assertThat(quote.promo().couponProblem()).isNull();
            assertThat(quote.lines()).anySatisfy(line -> {
                assertThat(line.label()).isEqualTo("Coupon HALF");
                assertThat(line.value()).isEqualTo("-₹23");
            });
            // 50% of ₹47 is ₹23 (whole rupees, down); (47 - 23 + 5) × 1.05 = 30.45, against 54.60 without it
            assertThat(quote.total().paise()).isEqualTo(3045);

            Booking booking = book("HALF", null, null);
            BookingOccurrence visit = booking.occurrences().get(0);
            assertThat(visit.price()).isEqualByComparingTo("30.45");
            assertThat(visit.discount().amount()).isEqualByComparingTo("24.15");
            assertThat(visit.discount().is(Discount.Kind.COUPON, "HALF")).isTrue();
        }

        @Test
        void theProfessionalIsPaidAsIfTheCustomerHadPaidInFull() {
            addCoupon("HALF", Coupon.Kind.PERCENT, 50, 150, 0, false, 1);
            Booking booking = payAll(book("HALF", null, null), "pay-1");

            Job job = app.partnerJobs.jobs(booking.maidId()).get(0);

            // 80% of the full ₹54.60, though the customer paid ₹30.45
            assertThat(job.amountPaid()).isEqualByComparingTo("30.45");
            assertThat(job.payout()).isEqualByComparingTo("43.68");
        }

        @Test
        void aCancelledVisitEarnsOnlyFromWhatTheCustomerPaidAndGivesTheCouponBack() {
            addCoupon("HALF", Coupon.Kind.PERCENT, 50, 150, 0, false, 1);
            Booking booking = payAll(book("HALF", null, null), "pay-1");
            assertThat(quote("HALF", null, null).promo().couponProblem()).isEqualTo("You've already used HALF.");

            app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE, null);

            assertThat(app.reload(booking).occurrences().get(0).coveredByPlatform()).isZero();
            assertThat(quote("HALF", null, null).promo().coupon()).isEqualTo("HALF");
        }

        @Test
        void aFirstVisitCouponStopsWorkingOnceAVisitIsPaid() {
            addCoupon("FIRST", Coupon.Kind.FLAT, 20, null, 0, true, 1);
            assertThat(app.promos.offers(customer)).extracting(PromoService.Offer::code).containsExactly("FIRST");
            payAll(book(null, null, null), "pay-1");

            assertThat(quote("FIRST", null, null).promo().couponProblem()).isEqualTo("FIRST is for a first visit only.");
            assertThat(app.promos.offers(customer)).isEmpty();
            assertThatThrownBy(() -> book("FIRST", null, null))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.fieldErrors()).containsKey("coupon"));
        }

        @Test
        void aSmallOrderIsToldHowMuchMoreToAdd() {
            addCoupon("BIG", Coupon.Kind.FLAT, 100, null, 499, false, 3);

            assertThat(quote("BIG", null, null).promo().couponProblem())
                    .isEqualTo("BIG works on services of ₹499 or more. Add ₹452 more to use it.");
            assertThat(quote("NOPE", null, null).promo().couponProblem())
                    .isEqualTo("NOPE isn't a coupon we know. Check the code.");
        }

        @Test
        void aSwitchedOffCouponIsNotOffered() {
            addCoupon("HALF", Coupon.Kind.PERCENT, 50, 150, 0, false, 1);
            app.promos.saveCoupon(admin, new PromoService.CouponDraft("HALF", "Test offer", null,
                    Coupon.Kind.PERCENT, 50, 150, 0, null, null, false, 1, false));

            assertThat(app.promos.offers(customer)).isEmpty();
            assertThat(quote("HALF", null, null).promo().coupon()).isNull();
        }
    }

    @Nested
    class ThePass {

        private void buy() {
            app.promos.buyPass(customer, PaymentMethod.UPI, Map.of("vpa", "maidondemand.demo@okbank"),
                    new IdempotencyKey("pass-1"));
        }

        @Test
        void itPaysTheServicesSoTheCustomerPaysTheFeeAndGst() {
            buy();

            CartService.QuoteView quote = quote(null, true, null);

            assertThat(quote.promo().pass().applied()).isTrue();
            // the ₹5 fee and its GST
            assertThat(quote.total().paise()).isEqualTo(525);
            Booking booking = book(null, true, null);
            assertThat(booking.occurrences().get(0).discount().kind()).isEqualTo(Discount.Kind.PASS);
            assertThat(app.promos.activePass(customer.accountId()).orElseThrow().visitsLeft()).isEqualTo(2);
        }

        @Test
        void buyingTwiceWithTheSameKeyChargesOnceAndASecondPassWaitsForTheFirstToRunOut() {
            buy();
            buy();
            assertThat(app.gateway.chargesExecuted()).isEqualTo(1);

            assertThatThrownBy(() -> app.promos.buyPass(customer, PaymentMethod.UPI,
                    Map.of("vpa", "maidondemand.demo@okbank"), new IdempotencyKey("pass-2")))
                    .isInstanceOfSatisfying(ConflictException.class,
                            e -> assertThat(e.code()).isEqualTo("PASS_ALREADY_ACTIVE"));
        }

        @Test
        void aCartLongerThanThePassCoversIsRefused() {
            buy();
            List<CartService.Item> long90 = List.of(new CartService.Item("sweeping-mopping", 90));

            CartService.QuoteView quote = cart.quote(customer, new CartService.Ask("bengaluru", long90,
                    CartService.Mode.SCHEDULED, Fixtures.ist(TUESDAY_TEN), BigDecimal.ZERO, null, true, null));

            assertThat(quote.promo().pass().problem()).isEqualTo("The Pass covers visits of up to 60 mins. This cart is 90 mins.");
        }

        @Test
        void noPassMeansNoPassDiscount() {
            assertThatThrownBy(() -> book(null, true, null))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.fieldErrors()).containsEntry("usePass",
                                    "You don't have a Pass with visits left"));
        }

        @Test
        void aPassAndACouponTogetherAreRefused() {
            buy();
            addCoupon("HALF", Coupon.Kind.PERCENT, 50, 150, 0, false, 1);

            assertThat(quote("HALF", true, null).promo().couponProblem())
                    .isEqualTo("Use a coupon or your Pass, not both");
        }
    }

    @Nested
    class Weekly {

        @Test
        void fourWeeklyVisitsAreOneBookingAWeekApartAllPaidAtCheckout() {
            CartService.QuoteView quote = quote(null, null, 4);
            assertThat(quote.repeat().visits()).isEqualTo(4);
            assertThat(quote.repeat().label()).isEqualTo("Every Tuesday at 10:00 am, 4 visits");
            assertThat(quote.total().paise()).isEqualTo(4 * 5460);

            Booking booking = book(null, null, 4);

            assertThat(booking.type()).isEqualTo(BookingType.RECURRING);
            assertThat(booking.occurrences()).hasSize(4);
            assertThat(Duration.between(booking.occurrences().get(0).slot().start(),
                    booking.occurrences().get(3).slot().start())).isEqualTo(Duration.ofDays(21));
            assertThat(booking.holdExpiresAt()).isNotNull();

            Booking paid = payAll(booking, "weekly-1");
            assertThat(paid.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(app.gateway.chargesExecuted()).isEqualTo(4);

            payAll(paid, "weekly-1");
            assertThat(app.gateway.chargesExecuted()).isEqualTo(4);
        }

        @Test
        void thePassPaysAsManyWeeklyVisitsAsItHasLeftAndACouponOnlyTheFirst() {
            app.promos.buyPass(customer, PaymentMethod.UPI, Map.of("vpa", "maidondemand.demo@okbank"),
                    new IdempotencyKey("pass-1"));

            Booking booking = book(null, true, 4);

            assertThat(booking.occurrences()).extracting(o -> o.discount() == null ? null : o.discount().kind())
                    .containsExactly(Discount.Kind.PASS, Discount.Kind.PASS, Discount.Kind.PASS, null);
            assertThat(app.promos.activePass(customer.accountId())).isEmpty();
        }

        @Test
        void repeatingNeedsATime() {
            assertThatThrownBy(() -> cart.book(customer, new CartService.BookRequest(home, "bengaluru", sweeping(),
                    CartService.Mode.INSTANT, null, BigDecimal.ZERO, null, null, null, 4), null))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.fieldErrors()).containsKey("repeat"));
        }

        @Test
        void aWeeklyQuoteBeforeATimeIsPickedIsOneVisitThatAsksForATime() {
            CartService.QuoteView quote = cart.quote(customer, new CartService.Ask("bengaluru", sweeping(),
                    CartService.Mode.SCHEDULED, null, BigDecimal.ZERO, null, null, 4));

            assertThat(quote.repeat().visits()).isEqualTo(1);
            assertThat(quote.repeat().note()).isEqualTo("Pick a time to repeat it every week");
            assertThat(quote.total().label()).isEqualTo("To pay");
        }
    }
}
