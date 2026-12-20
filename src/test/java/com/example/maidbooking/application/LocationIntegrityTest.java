package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.LocationIntegrity.Action;
import com.example.maidbooking.application.LocationIntegrity.Mode;
import com.example.maidbooking.application.LocationIntegrity.Rules;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.photo.LocationReading;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class LocationIntegrityTest {

    /** The customer's home, a reading at the door (about 40 m off) and one across town (about 4.5 km). */
    private static final double HOME_LAT = 12.9719;
    private static final double HOME_LNG = 77.6412;
    private static final LocationReading AT_THE_DOOR = new LocationReading(12.9722, 77.6414, 15.0, false);
    private static final LocationReading ACROSS_TOWN = new LocationReading(12.9352, 77.6245, 20.0, false);
    private static final LocationReading FAKED = new LocationReading(12.9722, 77.6414, 5.0, true);
    private static final Principal ASHA = new Principal("acc-asha", Role.PARTNER, "pro-asha", "s-1");

    private final InMemoryAuditLog log = new InMemoryAuditLog();
    private final AuditTrail audit = new AuditTrail(log, new MutableClock(Fixtures.NOW));

    private LocationIntegrity integrity(Mode mocked, Mode far) {
        return new LocationIntegrity(new Rules(mocked, mocked, mocked, far, 500), audit);
    }

    private static Booking booking(Double lat, Double lng) {
        BookingOccurrence visit = new BookingOccurrence("occ-1",
                new TimeSlot(Fixtures.ist("2027-01-04T10:00"), Fixtures.ist("2027-01-04T11:00")), BigDecimal.TEN,
                OccurrenceStatus.CONFIRMED);
        return new Booking("bk-1", "pro-asha", "cust-1", BookingType.SCHEDULED, Skill.CLEANING, Fixtures.NOW, null,
                new CustomerDetails("Test Customer", "9876500001", "Flat 2, Test Road, Indiranagar, Bengaluru", lat,
                        lng), List.of(visit), PartnerDecision.ACCEPTED, "1234", 1);
    }

    private List<String> recorded() {
        return log.recent(50, null, null).stream().map(AuditEntry::action).toList();
    }

    @Test
    void aMockedReadingIsIgnoredRecordedOrRefusedAsTheModeSays() {
        Booking booking = booking(HOME_LAT, HOME_LNG);

        assertThatCode(() -> integrity(Mode.OFF, Mode.OFF).check(ASHA, Action.ARRIVED, booking, "occ-1", FAKED))
                .doesNotThrowAnyException();
        assertThat(recorded()).isEmpty();

        integrity(Mode.RECORD, Mode.OFF).check(ASHA, Action.ON_THE_WAY, booking, "occ-1", FAKED);
        assertThat(recorded()).containsExactly("MOCK_LOCATION");

        assertThatThrownBy(() -> integrity(Mode.BLOCK, Mode.OFF).check(ASHA, Action.LOCATION, booking, "occ-1", FAKED))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("MOCK_LOCATION"));
    }

    @Test
    void eachActionHasItsOwnModeForMockedReadings() {
        LocationIntegrity production = new LocationIntegrity(Rules.standard(), audit);
        Booking booking = booking(HOME_LAT, HOME_LNG);

        production.check(ASHA, Action.ON_THE_WAY, booking, "occ-1", FAKED);
        production.check(ASHA, Action.LOCATION, booking, "occ-1", FAKED);
        assertThat(recorded()).containsExactly("MOCK_LOCATION", "MOCK_LOCATION");
        assertThatThrownBy(() -> production.check(ASHA, Action.ARRIVED, booking, "occ-1", FAKED))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("MOCK_LOCATION"));
    }

    @Test
    void arrivingFarFromTheAddressIsRefusedAndAtTheDoorIsNot() {
        LocationIntegrity blocking = integrity(Mode.OFF, Mode.BLOCK);
        Booking booking = booking(HOME_LAT, HOME_LNG);

        assertThatCode(() -> blocking.check(ASHA, Action.ARRIVED, booking, "occ-1", AT_THE_DOOR))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> blocking.check(ASHA, Action.ARRIVED, booking, "occ-1", ACROSS_TOWN))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    assertThat(e.code()).isEqualTo("TOO_FAR_TO_ARRIVE");
                    assertThat(e.getMessage()).contains("4.5 km");
                });
        assertThatThrownBy(() -> blocking.check(ASHA, Action.ARRIVED, booking, "occ-1", null))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("LOCATION_NEEDED"));
        // Only arriving is about the address: on the way, anywhere is fine.
        assertThatCode(() -> blocking.check(ASHA, Action.ON_THE_WAY, booking, "occ-1", ACROSS_TOWN))
                .doesNotThrowAnyException();
    }

    @Test
    void aFarArrivalCanBeRecordedInsteadAndAnAddressWithoutAMapPointCantBeChecked() {
        integrity(Mode.OFF, Mode.RECORD).check(ASHA, Action.ARRIVED, booking(HOME_LAT, HOME_LNG), "occ-1", ACROSS_TOWN);
        assertThat(recorded()).containsExactly("ARRIVED_FAR");

        assertThatCode(() -> integrity(Mode.OFF, Mode.BLOCK)
                .check(ASHA, Action.ARRIVED, booking(null, null), "occ-1", ACROSS_TOWN)).doesNotThrowAnyException();
    }

    @Test
    void aVagueFixGetsTheBenefitOfTheDoubtUpToTheArrivalDistanceAgain() {
        LocationIntegrity blocking = integrity(Mode.OFF, Mode.BLOCK);
        Booking booking = booking(HOME_LAT, HOME_LNG);
        // About 780 m away: too far with a 50 m fix, close enough with a 300 m one, and a 5 km fix counts as 500 m.
        LocationReading sharp = new LocationReading(12.9789, 77.6412, 50.0, false);
        LocationReading vague = new LocationReading(12.9789, 77.6412, 300.0, false);
        LocationReading useless = new LocationReading(12.9352, 77.6245, 5000.0, false);

        assertThat(blocking.distanceMeters(booking, sharp)).isBetween(770, 790);
        assertThat(blocking.far(blocking.distanceMeters(booking, sharp), sharp)).isTrue();
        assertThat(blocking.far(blocking.distanceMeters(booking, vague), vague)).isFalse();
        assertThat(blocking.far(blocking.distanceMeters(booking, useless), useless)).isTrue();
    }
}
