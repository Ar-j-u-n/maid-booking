package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.relationship.GiftCard;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.RateLimitedException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Wallet;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAddressRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.infrastructure.persistence.InMemoryFavouriteRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryGiftCardRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryRatingRepository;
import com.example.maidbooking.domain.payment.CardPaymentStrategy;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.UpiPaymentStrategy;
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
 * Ratings both ways, favourites, gift cards and what blocks a customer deleting their account. The clock is Monday
 * 4 Jan 2027, 09:00 IST; the visit is Tuesday 5 Jan, 10:00 to 10:30, done at 10:30.
 */
class RelationshipTest {

    private TestApp app;
    private CartService cart;
    private RatingService ratings;
    private FavouriteService favourites;
    private GiftCardService giftCards;
    private InMemoryGiftCardRepository cards;
    private final RelationshipPolicy policy = RelationshipPolicy.standard();
    private final Principal customer = new Principal("cust-a", Role.CUSTOMER, null, "s-a");
    private final Principal other = new Principal("cust-b", Role.CUSTOMER, null, "s-b");
    private final Principal admin = new Principal("admin-1", Role.ADMIN, null, "s-admin");
    private Maid asha;
    private Principal ashaSignedIn;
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
        Maid built = Fixtures.maid().name("Asha Rao").skills(Skill.CLEANING).rating(4.5).build();
        // Four seeded ratings averaging 4.5: the starting point.
        asha = app.add(built.withDetails(built.name(), built.locality(), new MaidProfile("", List.of(), 3, 4, null)));
        ashaSignedIn = new Principal("acc-asha", Role.PARTNER, asha.id(), "s-asha");
        ratings = new RatingService(app.bookings, app.maids, new InMemoryRatingRepository(), app.catalogue, app.locks,
                audit, app.clock, policy);
        favourites = new FavouriteService(new InMemoryFavouriteRepository(), app.bookings, app.maids, app.catalogue,
                app.clock, policy);
        cards = new InMemoryGiftCardRepository();
        giftCards = new GiftCardService(cards, app.ledger, new InMemoryAccountRepository(),
                new PaymentMethodStrategies(List.of(new CardPaymentStrategy(), new UpiPaymentStrategy())), app.gateway,
                new InMemoryIdempotencyStore<>(), audit, app.clock, policy);
    }

    private Booking book(String preferred) {
        return cart.book(customer, new CartService.BookRequest(home, "bengaluru",
                List.of(new CartService.Item("sweeping-mopping", 30)), CartService.Mode.SCHEDULED,
                Fixtures.ist("2027-01-05T10:00"), BigDecimal.ZERO, null, null, null, null, preferred), null).value();
    }

    /** Booked, paid, accepted, started and done at 10:30. */
    private Booking doneVisit() {
        Booking booking = book(null);
        app.payUpi(booking, null, "pay-" + booking.id());
        app.partnerJobs.accept(booking.id());
        app.clock.set(Fixtures.ist("2027-01-05T10:00"));
        app.partnerJobs.startVisit(booking.id(), booking.soleOccurrence().id(), booking.startCode());
        app.clock.set(Fixtures.ist("2027-01-05T10:30"));
        return app.partnerJobs.completeVisit(booking.id(), booking.soleOccurrence().id());
    }

    private static void assertConflict(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo(code));
    }

    @Nested
    class Ratings {

        @Test
        void aDoneVisitIsRatedOnceAndMovesTheProfessionalsRating() {
            Booking booking = doneVisit();
            String visit = booking.soleOccurrence().id();
            assertThat(ratings.pending(customer)).singleElement().satisfies(p -> {
                assertThat(p.occurrenceId()).isEqualTo(visit);
                assertThat(p.maidName()).isEqualTo("Asha Rao");
                assertThat(p.title()).isEqualTo("Sweeping & Mopping");
                assertThat(p.rateBy()).isEqualTo(Fixtures.ist("2027-01-12T10:30"));
            });

            ratings.rate(customer, booking.id(), visit, 5, List.of("On time", "Thorough"), " Spotless ");

            // (4.5 × 4 + 5) / 5
            Maid rated = app.maids.findById(asha.id()).orElseThrow();
            assertThat(rated.rating()).isEqualTo(4.6);
            assertThat(rated.profile().reviewCount()).isEqualTo(5);
            assertThat(ratings.pending(customer)).isEmpty();
            RatingService.VisitView view = ratings.forBooking(customer, booking.id()).visits().get(0);
            assertThat(view.stars()).isEqualTo(5);
            assertThat(view.comment()).isEqualTo("Spotless");
            assertThat(view.canRate()).isFalse();

            assertConflict(() -> ratings.rate(customer, booking.id(), visit, 1, List.of(), null), "ALREADY_RATED");
            assertThat(app.maids.findById(asha.id()).orElseThrow().profile().reviewCount()).isEqualTo(5);
        }

        @Test
        void onlyTheCustomerRatesADoneVisitWithinAWeekWithTagsFromTheList() {
            Booking booked = book(null);
            assertConflict(() -> ratings.rate(customer, booked.id(), booked.soleOccurrence().id(), 4, List.of(), null),
                    "VISIT_NOT_COMPLETED");
            app.cancel(booked, CancellationScope.SINGLE_OCCURRENCE, null);

            Booking booking = doneVisit();
            String visit = booking.soleOccurrence().id();
            assertThatThrownBy(() -> ratings.rate(other, booking.id(), visit, 4, List.of(), null))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> ratings.rate(customer, booking.id(), visit, 6, List.of(), null))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> ratings.rate(customer, booking.id(), visit, 4, List.of("Brilliant"), null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(((ValidationException) e).fieldErrors()).containsKey("tags"));

            app.clock.set(Fixtures.ist("2027-01-12T10:30"));
            assertConflict(() -> ratings.rate(customer, booking.id(), visit, 4, List.of(), null), "RATING_CLOSED");
            assertThat(ratings.pending(customer)).isEmpty();
        }

        @Test
        void theProfessionalRatesTheHouseholdOnceAndOnlyAdminsSeeIt() {
            Booking booking = doneVisit();
            String visit = booking.soleOccurrence().id();
            Principal stranger = new Principal("acc-x", Role.PARTNER, "pro-x", "s-x");
            assertThatThrownBy(() -> ratings.rateHousehold(stranger, booking.id(), visit, 5, null))
                    .isInstanceOf(ForbiddenException.class);

            ratings.rateHousehold(ashaSignedIn, booking.id(), visit, 4, "Friendly, a lot of dishes");

            assertThat(ratings.ratedByMaid(ashaSignedIn, asha.id())).containsExactly(visit);
            assertConflict(() -> ratings.rateHousehold(ashaSignedIn, booking.id(), visit, 5, null), "ALREADY_RATED");
            RatingService.HouseholdSummary summary = ratings.household(admin, "cust-a");
            assertThat(summary.average()).isEqualTo(4.0);
            assertThat(summary.ratings()).singleElement().satisfies(r -> {
                assertThat(r.maidName()).isEqualTo("Asha Rao");
                assertThat(r.note()).isEqualTo("Friendly, a lot of dishes");
            });
            assertThatThrownBy(() -> ratings.household(customer, "cust-a")).isInstanceOf(ForbiddenException.class);
        }
    }

    @Nested
    class Favourites {

        @Test
        void aProfessionalIsKeptAfterAVisitWithWhatWasBookedLastTime() {
            assertConflict(() -> favourites.add(customer, asha.id()), "NOT_YOUR_PROFESSIONAL");
            Booking booking = doneVisit();

            List<FavouriteService.FavouriteView> list = favourites.add(customer, asha.id());
            favourites.add(customer, asha.id());

            assertThat(list).singleElement().satisfies(f -> {
                assertThat(f.name()).isEqualTo("Asha Rao");
                assertThat(f.bookable()).isTrue();
                assertThat(f.lastBookingId()).isEqualTo(booking.id());
                assertThat(f.lastItems()).containsExactly(new FavouriteService.Item("sweeping-mopping", 30));
            });
            assertThat(favourites.list(customer)).hasSize(1);
            assertThat(favourites.list(other)).isEmpty();
            assertThat(favourites.remove(customer, asha.id())).isEmpty();
        }

        @Test
        void theCartAsksTheFavouriteFirstAndSaysWhetherTheyAreFree() {
            app.add(Fixtures.maid().name("Bina").skills(Skill.CLEANING).rating(5.0).build());
            CartService.Ask ask = new CartService.Ask("bengaluru", List.of(new CartService.Item("sweeping-mopping", 30)),
                    CartService.Mode.SCHEDULED, Fixtures.ist("2027-01-05T10:00"), BigDecimal.ZERO, null, null, null,
                    asha.id());

            CartService.PreferredView preferred = cart.quote(customer, ask).preferred();
            assertThat(preferred.free()).isTrue();
            assertThat(preferred.note()).isEqualTo("Asha is free then and will be asked first.");
            assertThat(cart.quote(customer, new CartService.Ask("bengaluru", ask.items(), CartService.Mode.SCHEDULED,
                    null, BigDecimal.ZERO, null, null, null, asha.id())).preferred().free()).isNull();
            assertThat(cart.quote(customer, new CartService.Ask("bengaluru", ask.items(), CartService.Mode.SCHEDULED,
                    ask.start(), BigDecimal.ZERO, null, null, null)).preferred()).isNull();

            // Bina is rated higher, so she would be picked; asking for Asha gets Asha.
            assertThat(book(asha.id()).maidId()).isEqualTo(asha.id());
            assertThat(cart.quote(customer, ask).preferred().free()).isFalse();
        }
    }

    @Nested
    class GiftCards {

        private GiftCardService.CardView buy(int amount, String key) {
            return giftCards.buy(customer, amount, PaymentMethod.UPI, Map.of("vpa", "maidondemand.demo@okbank"),
                    new IdempotencyKey(key)).value();
        }

        @Test
        void aCardIsBoughtOncePerKeyAndAddsItsAmountToMoneyOnce() {
            GiftCardService.CardView card = buy(500, "gift-1");
            assertThat(buy(500, "gift-1").id()).isEqualTo(card.id());
            assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
            assertThat(card.code()).matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}");
            assertThat(card.state()).isEqualTo("UNUSED");
            assertThat(giftCards.mine(other).cards()).isEmpty();

            Wallet wallet = giftCards.redeem(other, card.code().toLowerCase().replace("-", " "));

            assertThat(wallet.cash()).isEqualByComparingTo("500");
            assertConflict(() -> giftCards.redeem(customer, card.code()), "GIFT_CARD_USED");
            assertThat(giftCards.mine(customer).cards().get(0).state()).isEqualTo("USED");
            assertThat(giftCards.all(admin)).singleElement().satisfies(a -> {
                assertThat(a.lastFour()).isEqualTo(card.code().substring(10));
                assertThat(a.redeemedBy()).isEqualTo("cust-b");
            });
        }

        @Test
        void onlyAmountsOnSaleWithUpiOrACardAndExpiredCardsAreRefused() {
            assertThatThrownBy(() -> buy(300, "g-300")).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> giftCards.buy(customer, 500, PaymentMethod.BALANCE, Map.of(),
                    new IdempotencyKey("g-bal"))).isInstanceOf(ValidationException.class);
            GiftCardService.CardView card = buy(250, "g-250");
            app.clock.advance(Duration.ofDays(365));
            assertConflict(() -> giftCards.redeem(other, card.code()), "GIFT_CARD_EXPIRED");
        }

        @Test
        void wrongCodesAreLimitedSoCodesCantBeGuessed() {
            GiftCardService.CardView card = buy(250, "g-1");
            for (int i = 0; i < 5; i++) {
                assertThatThrownBy(() -> giftCards.redeem(other, "AAAA-BBBB-CCCC"))
                        .isInstanceOf(ValidationException.class);
            }
            assertThatThrownBy(() -> giftCards.redeem(other, card.code())).isInstanceOf(RateLimitedException.class);
            // Someone else isn't held back, and the limit passes after the hour.
            assertThat(giftCards.redeem(customer, card.code()).cash()).isEqualByComparingTo("250");
            app.clock.advance(Duration.ofMinutes(61));
            assertConflict(() -> giftCards.redeem(other, card.code()), "GIFT_CARD_USED");
        }

        @Test
        void codesAreStoredWithTheirHashAndTwoCanNeverBothUseOne() {
            GiftCardService.CardView view = buy(1000, "g-2");
            GiftCard stored = cards.findByBuyer("cust-a").get(0);
            assertThat(stored.codeHash()).isEqualTo(GiftCardService.hash(view.code())).isNotEqualTo(view.code());
            assertThat(cards.markRedeemed(stored.id(), "cust-b", app.clock.instant())).isTrue();
            assertThat(cards.markRedeemed(stored.id(), "cust-c", app.clock.instant())).isFalse();
        }
    }

    @Nested
    class Deletion {

        @Test
        void moneyAndPassVisitsLeftAreSortedOutFirst() {
            MoneyDeletionGuard money = new MoneyDeletionGuard(app.ledger);
            PassDeletionGuard pass = new PassDeletionGuard(app.promos, Fixtures.IST);
            Account account = Account.register(Role.CUSTOMER, "9876500101", null, app.clock.instant());
            assertThat(money.check(account)).isEmpty();
            assertThat(pass.check(account)).isEmpty();

            giftCards.redeem(new Principal(account.id(), Role.CUSTOMER, null, "s"), buy(250, "g-del").code());
            assertThat(money.check(account)).hasValueSatisfying(b -> {
                assertThat(b.code()).isEqualTo("MONEY_BALANCE");
                assertThat(b.message()).isEqualTo("Use your ₹250 of Money first, or ask support to pay it back to you");
            });

            app.promos.buyPass(new Principal(account.id(), Role.CUSTOMER, null, "s"), PaymentMethod.UPI,
                    Map.of("vpa", "maidondemand.demo@okbank"), new IdempotencyKey("pass-del"));
            assertThat(pass.check(account)).hasValueSatisfying(b -> {
                assertThat(b.code()).isEqualTo("PASS_VISITS_LEFT");
                assertThat(b.message()).isEqualTo("Use your 3 Pass visits first, or wait until the Pass ends on 3 Feb");
            });
        }

        private GiftCardService.CardView buy(int amount, String key) {
            return giftCards.buy(customer, amount, PaymentMethod.UPI, Map.of("vpa", "maidondemand.demo@okbank"),
                    new IdempotencyKey(key)).value();
        }
    }
}
