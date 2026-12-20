package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingType;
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
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * How the cart picks its one professional: only those with every skill, free for the whole visit, in the city;
 * the address's area first, then the best rated, then whoever has the fewest visits that day. Scheduled for
 * Tuesday 5 Jan 2027, 10:00 IST (the clock is Monday 09:00).
 */
class ProfessionalAssignmentTest {

    private TestApp app;
    private CartService cart;
    private final Principal customer = new Principal("cust-a", Role.CUSTOMER, null, "session-a");
    private String indiranagar;

    @BeforeEach
    void setUp() {
        app = new TestApp();
        AuditTrail audit = new AuditTrail(new InMemoryAuditLog(), app.clock);
        AddressService addresses = new AddressService(new InMemoryAddressRepository(), app.locks, audit, app.clock);
        cart = new CartService(app.catalogue, app.maids, app.availability,
                addresses, new InMemoryAccountRepository(), app.bookingService, app.rules, app.promos, app.clock, Fixtures.IST,
                new CartService.Limits(8, 240));
        indiranagar = addresses.add(customer, new AddressService.Details(AddressLabel.HOME, "Flat 1", null,
                "Indiranagar", null, "bengaluru", "560038", null, null)).id();
    }

    private Booking book(String... serviceIds) {
        List<CartService.Item> items = java.util.Arrays.stream(serviceIds)
                .map(id -> new CartService.Item(id, null)).toList();
        return cart.book(customer, new CartService.BookRequest(indiranagar, "bengaluru", items,
                CartService.Mode.SCHEDULED, Fixtures.ist("2027-01-05T10:00"), BigDecimal.ZERO), null).value();
    }

    @Test
    void theAddressAreaComesBeforeRating() {
        app.add(Fixtures.maid().name("Far Away").locality("Koramangala").skills(Skill.CLEANING).rating(4.9).build());
        Maid near = app.add(Fixtures.maid().name("Near By").locality("indiranagar").skills(Skill.CLEANING)
                .rating(4.1).build());

        Booking booking = book("sweeping-mopping");

        assertThat(booking.maidId()).isEqualTo(near.id());
        assertThat(booking.type()).isEqualTo(BookingType.SCHEDULED);
        assertThat(booking.service()).isEqualTo(Skill.CLEANING);
        assertThat(booking.tasks()).extracting(t -> t.serviceId()).containsExactly("sweeping-mopping");
    }

    @Test
    void thenTheBestRatedThenTheFewestVisitsThatDay() {
        Maid good = app.add(Fixtures.maid().name("Good").locality("HSR Layout").skills(Skill.CLEANING).rating(4.5)
                .build());
        Maid best = app.add(Fixtures.maid().name("Best").locality("HSR Layout").skills(Skill.CLEANING).rating(4.8)
                .build());
        assertThat(book("sweeping-mopping").maidId()).isEqualTo(best.id());

        // Two equally rated: the one with fewer visits that day.
        Maid busier = app.add(Fixtures.maid().name("Busier").locality("Jayanagar").skills(Skill.CLEANING).rating(4.9)
                .build());
        Maid freer = app.add(Fixtures.maid().name("Freer").locality("Jayanagar").skills(Skill.CLEANING).rating(4.9)
                .build());
        app.bookScheduled(busier, "2027-01-05T16:00", "2027-01-05T17:00");
        assertThat(book("dusting-wiping").maidId()).isEqualTo(freer.id());
        // Freer is now taken at 10:00; Busier is next, then Good is left out.
        assertThat(book("window-cleaning").maidId()).isEqualTo(busier.id());
        assertThat(book("fan-cleaning").maidId()).isEqualTo(good.id());
    }

    @Test
    void onlySomeoneWithEverySkillAndFreeForTheWholeVisit() {
        app.add(Fixtures.maid().name("Cleaner").locality("Indiranagar").skills(Skill.CLEANING).rating(5.0).build());
        Maid both = app.add(Fixtures.maid().name("Both").locality("Whitefield").skills(Skill.CLEANING, Skill.COOKING)
                .rating(4.0).build());
        Maid other = app.add(Fixtures.maid().name("Other").locality("Whitefield")
                .skills(Skill.CLEANING, Skill.COOKING).rating(3.9).build());
        // Busy from 11:00: can't take a 90-minute visit from 10:00.
        app.bookScheduled(both, "2027-01-05T11:00", "2027-01-05T12:00");

        Booking booking = book("home-cooking", "sweeping-mopping");

        assertThat(booking.maidId()).isEqualTo(other.id());
        assertThat(booking.occurrences().get(0).slot()).isEqualTo(
                Fixtures.slot("2027-01-05T10:00", "2027-01-05T11:30"));
        assertThat(booking.requiredSkills()).containsExactlyInAnyOrder(Skill.CLEANING, Skill.COOKING);
    }

    @Test
    void nobodyFreeIsNoProfessional() {
        Maid only = app.add(Fixtures.maid().name("Only").skills(Skill.CLEANING).build());
        app.bookScheduled(only, "2027-01-05T10:00", "2027-01-05T11:00");

        assertThatThrownBy(() -> book("sweeping-mopping"))
                .isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("NO_PROFESSIONAL"));
        // Nobody who cooks at all.
        assertThatThrownBy(() -> book("home-cooking"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("No single professional in Bengaluru");
    }

    @Test
    void instantAtABusyTimeCostsTheSurchargeLikeAScheduledVisit() {
        app.add(Fixtures.maid().skills(Skill.CLEANING).build());
        List<CartService.Item> items = List.of(new CartService.Item("sweeping-mopping", null));
        // Saturday 09:00: the visit starts at 09:30 (after the arrival window), inside the 08:00-11:00 weekend surcharge.
        app.clock.set(Fixtures.ist("2027-01-09T09:00"));

        CartService.QuoteView quote = cart.quote("bengaluru", items, CartService.Mode.INSTANT, null, BigDecimal.ZERO);
        Booking booking = cart.book(customer, new CartService.BookRequest(indiranagar, "bengaluru", items,
                CartService.Mode.INSTANT, null, BigDecimal.ZERO), null).value();

        // (₹47 + ₹5 fee + ₹20) + 5% GST.
        assertThat(quote.lines()).anySatisfy(line -> {
            assertThat(line.label()).isEqualTo("Weekend morning");
            assertThat(line.value()).isEqualTo("₹20");
        });
        assertThat(quote.total().paise()).isEqualTo(7_560L);
        assertThat(booking.activeTotal()).isEqualByComparingTo("75.60");
        assertThat(booking.occurrences().get(0).surcharge()).isEqualByComparingTo("20");

        // Monday morning has no surcharge.
        app.clock.set(Fixtures.ist("2027-01-11T09:00"));
        assertThat(cart.quote("bengaluru", items, CartService.Mode.INSTANT, null, BigDecimal.ZERO).total().paise())
                .isEqualTo(5_460L);
    }

    @Test
    void theCartPriceIsTheBookingsPrice() {
        app.add(Fixtures.maid().skills(Skill.CLEANING, Skill.DISHWASHING).build());
        Booking booking = book("sweeping-mopping", "utensils");
        // 47 + 47 + ₹5 fee = 99, plus 5% GST 4.95; not the professional's hourly rate.
        assertThat(booking.activeTotal()).isEqualByComparingTo("103.95");
        assertThat(CartService.visitMinutes(60)).isEqualTo(60);
        assertThat(CartService.visitMinutes(70)).isEqualTo(90);
    }
}
