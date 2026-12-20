package com.example.maidbooking.domain.maid;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.mondayToSaturday;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaidAvailabilityTest {

    private final Maid asha = maid().build(); // Mon-Sat 08:00-20:00 IST

    @Test
    void fixtureDatesAreTheExpectedWeekdays() {
        assertThat(LocalDate.of(2027, 1, 4).getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(LocalDate.of(2027, 1, 10).getDayOfWeek()).isEqualTo(DayOfWeek.SUNDAY);
    }

    @Test
    void slotInsideWorkingHoursIsCovered() {
        assertThat(asha.isWithinAvailability(slot("2027-01-05T10:00", "2027-01-05T12:00"))).isTrue();
    }

    @Test
    void slotFillingTheWholeWindowIsCoveredButOneMinuteOutsideIsNot() {
        assertThat(asha.isWithinAvailability(slot("2027-01-05T08:00", "2027-01-05T20:00"))).isTrue();
        assertThat(asha.isWithinAvailability(slot("2027-01-05T07:59", "2027-01-05T09:00"))).isFalse();
        assertThat(asha.isWithinAvailability(slot("2027-01-05T19:00", "2027-01-05T20:01"))).isFalse();
    }

    @Test
    void dayOffIsNotCovered() {
        assertThat(asha.isWithinAvailability(slot("2027-01-10T10:00", "2027-01-10T12:00"))).isFalse();
    }

    @Test
    void slotCrossingMidnightIsNotCoveredByADailyWindow() {
        Maid nightShift = maid().onlyWindow(mondayToSaturday("00:00", "23:59")).build();

        assertThat(nightShift.isWithinAvailability(slot("2027-01-05T23:00", "2027-01-06T01:00"))).isFalse();
    }

    @Test
    void windowsAreReadInTheMaidsTimeZone() {
        // 04:30Z = 10:00 IST (inside); 02:00Z = 07:30 IST (before work)
        assertThat(asha.isWithinAvailability(TimeSlot.of(
                Instant.parse("2027-01-05T04:30:00Z"), Instant.parse("2027-01-05T06:30:00Z")))).isTrue();
        assertThat(asha.isWithinAvailability(TimeSlot.of(
                Instant.parse("2027-01-05T02:00:00Z"), Instant.parse("2027-01-05T03:00:00Z")))).isFalse();
    }

    @Test
    void oneOffWindowAddsExtraAvailability() {
        Maid sundayToo = maid()
                .plusWindow(new AvailabilityWindow.OneOff(slot("2027-01-10T09:00", "2027-01-10T13:00")))
                .build();

        assertThat(sundayToo.isWithinAvailability(slot("2027-01-10T10:00", "2027-01-10T12:00"))).isTrue();
        assertThat(sundayToo.isWithinAvailability(slot("2027-01-10T12:00", "2027-01-10T14:00"))).isFalse();
    }

    @Test
    void availableMeansInsideAWindowAndClearOfBookedSlots() {
        TimeSlot wanted = slot("2027-01-05T10:00", "2027-01-05T12:00");

        assertThat(asha.isAvailableFor(wanted, List.of())).isTrue();
        assertThat(asha.isAvailableFor(wanted, List.of(slot("2027-01-05T11:00", "2027-01-05T13:00")))).isFalse();
        assertThat(asha.isAvailableFor(wanted, List.of(
                slot("2027-01-05T08:00", "2027-01-05T10:00"),
                slot("2027-01-05T12:00", "2027-01-05T14:00")))).isTrue();
        assertThat(asha.isAvailableFor(slot("2027-01-10T10:00", "2027-01-10T12:00"), List.of())).isFalse();
    }

    @Test
    void priceIsProRataOfTheHourlyRate() {
        assertThat(asha.quote(slot("2027-01-05T10:00", "2027-01-05T12:00"))).isEqualByComparingTo("600.00");
        assertThat(asha.quote(slot("2027-01-05T10:00", "2027-01-05T10:20"))).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    @Test
    void onboardingRejectsBadData() {
        assertThatThrownBy(() -> maid().rating(5.5).build()).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> maid().rate("0").build()).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> maid().name(" ").build()).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> mondayToSaturday("18:00", "08:00")).isInstanceOf(ValidationException.class);
    }
}
