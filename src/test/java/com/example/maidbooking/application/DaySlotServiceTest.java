package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.ist;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.DaySlotService.DayMatch;
import com.example.maidbooking.application.DaySlotService.DaySlots;
import com.example.maidbooking.domain.discovery.DaySearchCriteria;
import com.example.maidbooking.domain.discovery.TimeOfDay;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.infrastructure.seed.DemoMaids;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The customer app's calendar, on the demo catalogue. The clock is Mon 4 Jan 2027 09:00 IST, so today's
 * first open visit is 10:00 (09:30 is the earliest start, and visits start on the hour).
 */
class DaySlotServiceTest {

    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    private static final LocalDate TUESDAY = LocalDate.of(2027, 1, 5);
    private static final LocalDate SUNDAY = LocalDate.of(2027, 1, 10);

    private final TestApp app = new TestApp();

    @BeforeEach
    void seed() {
        DemoMaids.all().forEach(app::add);
    }

    private static TimeSlot visit(String start) {
        return TimeSlot.of(ist(start), ist(start).plusSeconds(3600));
    }

    @Test
    void aFullDayRunsFromSevenToTheLastVisitAtEight() {
        DaySlots day = app.daySlots.openSlots("pro-asha", Skill.CLEANING, TUESDAY);

        assertThat(day.slots()).hasSize(14);
        assertThat(day.slots().get(0)).isEqualTo(visit("2027-01-05T07:00"));
        assertThat(day.slots().get(13)).isEqualTo(visit("2027-01-05T20:00"));
        assertThat(day.price()).isEqualByComparingTo("449");
    }

    @Test
    void todayStartsAtLeastThirtyMinutesFromNow() {
        DaySlots day = app.daySlots.openSlots("pro-asha", Skill.COOKING, MONDAY);

        assertThat(day.slots().get(0)).isEqualTo(visit("2027-01-04T10:00"));
        assertThat(day.price()).isEqualByComparingTo("549");
    }

    @Test
    void workingHoursAndDaysOffComeFromTheMaid() {
        assertThat(app.daySlots.openSlots("pro-lakshmi", Skill.CLEANING, TUESDAY).slots())
                .hasSize(8).last().isEqualTo(visit("2027-01-05T14:00"));
        assertThat(app.daySlots.openSlots("pro-lakshmi", Skill.CLEANING, SUNDAY).slots()).isEmpty();
    }

    @Test
    void aHeldOrBookedVisitIsNotOpen() {
        app.bookScheduled(app.maids.findById("pro-asha").orElseThrow(), "2027-01-05T10:00", "2027-01-05T11:00");

        assertThat(app.daySlots.openSlots("pro-asha", Skill.CLEANING, TUESDAY).slots())
                .hasSize(13).doesNotContain(visit("2027-01-05T10:00"));
    }

    @Test
    void datesOutsideTheSevenDayWindowAndServicesSheDoesNotOfferAreRefused() {
        assertThatThrownBy(() -> app.daySlots.openSlots("pro-asha", Skill.CLEANING, MONDAY.minusDays(1)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("has passed");
        assertThatThrownBy(() -> app.daySlots.openSlots("pro-asha", Skill.CLEANING, MONDAY.plusDays(7)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("7 days");
        assertThatThrownBy(() -> app.daySlots.openSlots("pro-farida", Skill.CLEANING, TUESDAY))
                .isInstanceOf(ValidationException.class).hasMessageContaining("does not offer CLEANING");
    }

    @Test
    void daySearchListsWhoCanComeEarliestFirst() {
        var results = app.daySlots.search(new DaySearchCriteria("indiranagar", Skill.CLEANING, TUESDAY,
                null, null, null));

        assertThat(results).extracting(m -> m.maid().id()).containsExactly("pro-lakshmi", "pro-asha");
        DayMatch lakshmi = results.get(0);
        assertThat(lakshmi.earliestSlot()).isEqualTo(visit("2027-01-05T07:00"));
        assertThat(lakshmi.matchingSlots()).isEqualTo(8);
        assertThat(lakshmi.price()).isEqualByComparingTo("499");
    }

    @Test
    void daySearchFiltersByTimeOfDayRatingAndPricePerService() {
        var evening = app.daySlots.search(new DaySearchCriteria("Indiranagar", Skill.CLEANING, TUESDAY,
                TimeOfDay.EVENING, null, null));
        assertThat(evening).extracting(m -> m.maid().id()).containsExactly("pro-asha");
        assertThat(evening.get(0).matchingSlots()).isEqualTo(5);

        var cheapCooks = app.daySlots.search(new DaySearchCriteria("Indiranagar", Skill.COOKING, TUESDAY,
                null, null, new BigDecimal("560")));
        assertThat(cheapCooks).extracting(m -> m.maid().id()).containsExactly("pro-asha");

        var topRated = app.daySlots.search(new DaySearchCriteria("HSR Layout", Skill.DISHWASHING, TUESDAY,
                null, 4.5, null));
        assertThat(topRated).extracting(m -> m.maid().id()).containsExactly("pro-kavya", "pro-geetha");
    }

    @Test
    void demoCatalogueHasNineProfessionalsInThreeLocalities() {
        assertThat(DemoMaids.all()).hasSize(9);
        assertThat(DemoMaids.all()).extracting(Maid::locality).containsOnly("Indiranagar", "Koramangala", "HSR Layout");
        Maid asha = DemoMaids.all().get(0);
        assertThat(asha.profile().languages()).contains("Kannada");
        assertThat(asha.pricing().rateFor(Skill.DISHWASHING)).isEqualByComparingTo("299");
    }
}
