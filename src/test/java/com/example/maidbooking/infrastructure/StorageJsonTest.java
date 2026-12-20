package com.example.maidbooking.infrastructure;

import static com.example.maidbooking.support.Fixtures.NOW;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.CancellationResult;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.location.WaitlistEntry;
import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import com.example.maidbooking.infrastructure.seed.DemoMaids;
import com.example.maidbooking.support.Fixtures;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Every stored record reads back equal to what was written. */
class StorageJsonTest {

    private final StorageJson json = new StorageJson();

    private <T> T roundTrip(T value, Class<T> type) {
        return json.read(json.write(value), type);
    }

    @Test
    void professionalsWithWeeklyAndOneOffWindows() {
        for (Maid maid : DemoMaids.all()) {
            assertThat(roundTrip(maid, Maid.class)).isEqualTo(maid);
        }
        Maid withOneOff = Fixtures.maid()
                .plusWindow(new AvailabilityWindow.OneOff(slot("2027-01-10T08:00", "2027-01-10T12:00")))
                .build();
        Maid read = roundTrip(withOneOff, Maid.class);
        assertThat(read).isEqualTo(withOneOff);
        assertThat(read.availability()).hasSize(2).last().isInstanceOf(AvailabilityWindow.OneOff.class);
        assertThat(json.write(withOneOff)).contains("\"kind\":\"WEEKLY\"").doesNotContain("\"active\"");
    }

    @Test
    void professionalsInOtherCitiesAndOlderRecordsWithoutACity() {
        for (Maid maid : DemoMaids.otherCities()) {
            assertThat(roundTrip(maid, Maid.class)).isEqualTo(maid);
        }
        Maid asha = DemoMaids.all().get(0);
        String stored = json.write(asha);
        assertThat(stored).contains("\"city\":\"bengaluru\"");
        // Stored before cities existed: no city, read as Bengaluru.
        Maid older = json.read(stored.replace(",\"city\":\"bengaluru\"", ""), Maid.class);
        assertThat(older.city()).isEqualTo("bengaluru");
        assertThat(older).isEqualTo(asha);
    }

    @Test
    void addressesAndWaitlistEntries() {
        Address address = Address.create("acc-1", AddressLabel.HOME, "Flat 2", "Test Road", "Andheri West", null,
                null, "400053", 19.1364, 72.8296, NOW);
        assertThat(address.city()).isEqualTo("mumbai");
        assertThat(roundTrip(address, Address.class)).isEqualTo(address);
        WaitlistEntry entry = WaitlistEntry.create("Jaipur", "302001", "9811100011", null, NOW);
        assertThat(roundTrip(entry, WaitlistEntry.class)).isEqualTo(entry);
    }

    @Test
    void bookingThroughItsLifecycle() {
        Maid maid = Fixtures.maid().build();
        Booking booking = Booking.create(maid.id(), "cust-1", BookingType.SCHEDULED, Skill.CLEANING,
                List.of(slot("2027-01-05T10:00", "2027-01-05T11:00"), slot("2027-01-06T10:00", "2027-01-06T11:00")),
                maid.pricing(), NOW, NOW.plusSeconds(600),
                new CustomerDetails("Priya Sharma", "9876543210", "Flat 4B, 12th Main, Indiranagar"));
        assertThat(roundTrip(booking, Booking.class)).isEqualTo(booking);

        String first = booking.occurrences().get(0).id();
        Booking started = booking.confirm(first).accept().startVisit(first, booking.startCode(),
                slot("2027-01-05T10:00", "2027-01-05T11:00").start(), false);
        Booking read = roundTrip(started, Booking.class);
        assertThat(read).isEqualTo(started);
        assertThat(read.status()).isEqualTo(started.status());
        assertThat(read.startCode()).isEqualTo(booking.startCode());
    }

    @Test
    void cartBookingsKeepTheirTasksAndOlderOnesReadWithout() {
        Maid maid = Fixtures.maid().build();
        Booking cart = Booking.forCart(maid.id(), "cust-1", BookingType.INSTANT, Skill.CLEANING,
                slot("2027-01-04T09:35", "2027-01-04T10:35"), new BigDecimal("123.95"), BigDecimal.ZERO,
                new BigDecimal("20.00"), List.of(new BookingTask("sweeping-mopping", "Sweeping & Mopping", 30,
                        Skill.CLEANING), new BookingTask("utensils", "Utensils", 30, Skill.DISHWASHING)),
                1, NOW, NOW.plusSeconds(600), null);
        Booking read = roundTrip(cart, Booking.class);
        assertThat(read).isEqualTo(cart);
        assertThat(read.requiredSkills()).containsExactlyInAnyOrder(Skill.CLEANING, Skill.DISHWASHING);

        Booking single = Booking.create(maid.id(), "cust-1", BookingType.SCHEDULED, Skill.COOKING,
                List.of(slot("2027-01-05T10:00", "2027-01-05T11:00")), maid.pricing(), NOW);
        String older = json.write(single).replace(",\"tasks\":[]", "");
        assertThat(older).doesNotContain("tasks");
        assertThat(json.read(older, Booking.class)).isEqualTo(single);
    }

    @Test
    void addressNamesAndRulesFromBeforeTheServiceFee() {
        Address named = Address.create("acc-1", AddressLabel.OTHER, "Mum's place", "House 7", null, "Powai", null,
                null, "400076", null, null, NOW);
        assertThat(roundTrip(named, Address.class)).isEqualTo(named);
        RuleSet rules = RuleSet.standard();
        String stored = json.write(rules);
        assertThat(stored).contains("\"serviceFee\":5.00");
        RuleSet older = json.read(stored.replace(",\"serviceFee\":5.00", ""), RuleSet.class);
        assertThat(older.pricing().serviceFee()).isEqualByComparingTo("5");
        assertThat(older).isEqualTo(rules);
    }

    @Test
    void paymentsAndCancellationResults() {
        PaymentRecord paid = PaymentRecord.succeeded("b1", "o1", PaymentMethod.UPI, new BigDecimal("449.00"),
                "mock-1", new IdempotencyKey("pay-1"), NOW);
        PaymentRecord refunded = paid.refund(new BigDecimal("224.50"), NOW.plusSeconds(60));
        assertThat(roundTrip(paid, PaymentRecord.class)).isEqualTo(paid);
        assertThat(roundTrip(refunded, PaymentRecord.class)).isEqualTo(refunded);

        Maid maid = Fixtures.maid().build();
        Booking booking = Booking.create(maid.id(), "cust-1", BookingType.SCHEDULED, Skill.CLEANING,
                List.of(slot("2027-01-05T10:00", "2027-01-05T11:00")), maid.pricing(), NOW);
        CancellationResult result = new CancellationResult(booking,
                List.of(new RefundResult("o1", new BigDecimal("300.00"), new BigDecimal("150.00"), "PARTIAL")));
        assertThat(roundTrip(result, CancellationResult.class)).isEqualTo(result);
    }
}
