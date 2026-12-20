package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAddressRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Boost: when nobody is free at a time in their usual hours, the customer may add the rule set's boost (₹100) to
 * ask professionals who are open to work outside them. It never moves anyone's other bookings, it all goes to the
 * professional, and it comes back in full on any cancel. The clock is Monday 4 Jan 2027, 09:00 IST; visits are on
 * Tuesday 5 Jan. "Regular" works 08:00-20:00 and isn't open to boosts; "Open" works 08:00-12:00 and is.
 */
class BoostTest {

    private static final LocalDate TUESDAY = LocalDate.of(2027, 1, 5);

    private TestApp app;
    private CartService cart;
    private final Principal customer = new Principal("cust-a", Role.CUSTOMER, null, "session-a");
    private String home;
    private Maid regular;
    private Maid open;

    @BeforeEach
    void setUp() {
        app = new TestApp();
        AuditTrail audit = new AuditTrail(new InMemoryAuditLog(), app.clock);
        AddressService addresses = new AddressService(new InMemoryAddressRepository(), app.locks, audit, app.clock);
        cart = new CartService(app.catalogue, app.maids, app.availability,
                addresses, new InMemoryAccountRepository(), app.bookingService, app.rules, app.promos, app.clock, Fixtures.IST,
                new CartService.Limits(8, 240));
        home = addresses.add(customer, new AddressService.Details(AddressLabel.HOME, "Flat 1", null,
                "Indiranagar", null, "bengaluru", "560038", null, null)).id();
        regular = app.add(Fixtures.maid().name("Regular").skills(Skill.CLEANING).rating(4.9).build());
        open = app.add(Fixtures.maid().name("Open").skills(Skill.CLEANING).rating(4.1)
                .onlyWindow(Fixtures.mondayToSaturday("08:00", "12:00")).openToBoosts().build());
    }

    private List<CartService.Item> sweeping() {
        return List.of(new CartService.Item("sweeping-mopping", null));
    }

    private Booking book(String at, Boolean boost) {
        return cart.book(customer, new CartService.BookRequest(home, "bengaluru", sweeping(),
                CartService.Mode.SCHEDULED, Fixtures.ist(at), BigDecimal.ZERO, boost), null).value();
    }

    private CartService.SlotView slotAt(CartService.SlotsView view, String time) {
        return view.days().stream().filter(d -> d.date().equals(TUESDAY))
                .flatMap(d -> d.periods().stream()).flatMap(p -> p.slots().stream())
                .filter(s -> s.start().equals(Fixtures.ist("2027-01-05T" + time)))
                .findFirst().orElse(null);
    }

    @Nested
    class Slots {

        @Test
        void aTimeOutsideEveryonesHoursIsOfferedWithABoostWhenSomeoneIsOpenToIt() {
            CartService.SlotsView view = cart.slots("bengaluru", "Indiranagar", sweeping());

            // 20:00-21:00 is outside Regular's hours, so only Open (with a boost) can take it.
            assertThat(slotAt(view, "20:00").tag()).isEqualTo("Boost +₹100");
            assertThat(slotAt(view, "07:00").tag()).isEqualTo("Boost +₹100");
            // 10:00 is in Regular's hours: no boost.
            assertThat(slotAt(view, "10:00").tag()).isNull();
            assertThat(view.boostNote()).contains("Times marked Boost are outside");
        }

        @Test
        void withNobodyOpenToBoostsThoseTimesAreNotOffered() {
            app.add(open.withSchedule(open.availability(), open.skills(), open.pricing(), false));

            CartService.SlotsView view = cart.slots("bengaluru", "Indiranagar", sweeping());

            assertThat(slotAt(view, "20:00")).isNull();
            assertThat(slotAt(view, "10:00")).isNotNull();
            assertThat(view.boostNote()).isNull();
        }
    }

    @Nested
    class QuoteAndBook {

        @Test
        void theQuoteAddsTheBoostWithoutGst() {
            CartService.QuoteView quote = cart.quote("bengaluru", sweeping(), CartService.Mode.SCHEDULED,
                    Fixtures.ist("2027-01-05T20:00"), BigDecimal.ZERO);

            // ₹47 + ₹5 fee + 5% GST = ₹54.60, plus the ₹100 boost (no GST on it).
            assertThat(quote.boostPaise()).isEqualTo(10_000L);
            assertThat(quote.total().paise()).isEqualTo(15_460L);
            assertThat(quote.lines()).anySatisfy(line -> {
                assertThat(line.label()).isEqualTo("Boost");
                assertThat(line.value()).isEqualTo("₹100");
                assertThat(line.info()).contains("refunded in full if nobody accepts");
            });
        }

        @Test
        void aTimeSomeoneWorksHasNoBoost() {
            CartService.QuoteView quote = cart.quote("bengaluru", sweeping(), CartService.Mode.SCHEDULED,
                    Fixtures.ist("2027-01-05T10:00"), BigDecimal.ZERO);

            assertThat(quote.boostPaise()).isNull();
            assertThat(quote.total().paise()).isEqualTo(5_460L);
            assertThat(quote.lines()).noneMatch(line -> line.label().equals("Boost"));
        }

        @Test
        void bookingABoostedTimeNeedsTheCustomersOk() {
            assertThatThrownBy(() -> book("2027-01-05T20:00", null))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Add a ₹100 boost")
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("BOOST_NEEDED"));

            Booking booking = book("2027-01-05T20:00", true);

            assertThat(booking.maidId()).isEqualTo(open.id());
            BookingOccurrence visit = booking.occurrences().get(0);
            assertThat(visit.boost()).isEqualByComparingTo("100");
            assertThat(visit.price()).isEqualByComparingTo("154.60");
            assertThat(booking.isBoosted()).isTrue();
        }

        @Test
        void agreeingToABoostWhenSomeoneIsFreeAnywayCostsNothingExtra() {
            Booking booking = book("2027-01-05T10:00", true);

            assertThat(booking.maidId()).isEqualTo(regular.id());
            assertThat(booking.occurrences().get(0).boost()).isEqualByComparingTo("0");
            assertThat(booking.activeTotal()).isEqualByComparingTo("54.60");
        }

        @Test
        void aBoostNeverMovesAnotherBooking() {
            Booking first = book("2027-01-05T20:00", true);

            // Open is taken at 20:00 now; a second boost finds nobody rather than bumping the first.
            assertThatThrownBy(() -> book("2027-01-05T20:00", true))
                    .isInstanceOf(ConflictException.class)
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("NO_PROFESSIONAL"));
            assertThat(slotAt(cart.slots("bengaluru", "Indiranagar", sweeping()), "20:00")).isNull();
            assertThat(app.reload(first).maidId()).isEqualTo(open.id());
        }
    }

    @Nested
    class Money {

        @Test
        void theProfessionalKeepsAllOfTheBoostAndTheCommissionIsOnTheVisitOnly() {
            Booking booking = book("2027-01-05T20:00", true);
            app.payUpi(booking, booking.occurrences().get(0).id(), "pay-boost");

            Job job = app.partnerJobs.jobs(open.id()).get(0);

            // 20% commission on the ₹54.60 visit, none on the ₹100 boost: 43.68 + 100.
            assertThat(job.payout()).isEqualByComparingTo("143.68");
        }

        @Test
        void aLateCancelStillRefundsTheWholeBoost() {
            Booking booking = book("2027-01-05T20:00", true);
            app.payUpi(booking, booking.occurrences().get(0).id(), "pay-boost");
            app.clock.set(Fixtures.ist("2027-01-05T19:00")); // an hour before: no refund on the visit itself

            CancellationResult result = app.cancel(booking, CancellationScope.SINGLE_OCCURRENCE,
                    booking.occurrences().get(0).id());

            assertThat(result.totalRefunded()).isEqualByComparingTo("100");
        }
    }

    @Nested
    class HandOn {

        @Test
        void aBoostedBookingCanGoToSomeoneElseOpenToBoostsOutsideTheirHours() {
            Maid other = app.add(Fixtures.maid().name("Other").skills(Skill.CLEANING).rating(4.0)
                    .onlyWindow(Fixtures.mondayToSaturday("08:00", "12:00")).openToBoosts().build());
            Booking boosted = book("2027-01-05T20:00", true);
            app.payUpi(boosted, boosted.occurrences().get(0).id(), "pay-boost");
            String first = boosted.maidId();

            Dispatcher.Handover handover = app.dispatcher.handOn(boosted.id(), first, Dispatcher.Reason.DECLINED);

            assertThat(handover.handedOn()).isTrue();
            assertThat(handover.to()).isIn(open.id(), other.id()).isNotEqualTo(first);
            // The boost moves with the booking, so the new professional gets it.
            assertThat(app.reload(boosted).occurrences().get(0).boost()).isEqualByComparingTo("100");
        }
    }
}
