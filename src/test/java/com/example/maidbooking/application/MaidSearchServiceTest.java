package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.discovery.MaidFilterStrategy;
import com.example.maidbooking.domain.discovery.MaidSearchCriteria;
import com.example.maidbooking.domain.discovery.StandardMaidFilters;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MaidSearchServiceTest {

    private final TestApp app = new TestApp();
    private final MaidSearchCriteria tuesdayCleaning =
            MaidSearchCriteria.of("Indiranagar", Skill.CLEANING, slot("2027-01-05T10:00", "2027-01-05T12:00"));
    private Maid asha;

    @BeforeEach
    void maids() {
        asha = app.add(maid().name("Asha").rating(4.8).rate("350").skills(Skill.CLEANING, Skill.COOKING).build());
        app.add(maid().name("Bina").rating(4.2).rate("250").skills(Skill.CLEANING).build());
        app.add(maid().name("Chetan").rating(4.9).rate("300").gender(Gender.MALE)
                .skills(Skill.CLEANING, Skill.LAUNDRY).build());
        app.add(maid().name("Deepa").locality("Koramangala").rating(5.0).build());
    }

    private List<String> names(MaidSearchCriteria criteria) {
        return app.searchService.search(criteria).stream().map(match -> match.maid().name()).toList();
    }

    @Test
    void returnsMaidsInTheLocalityWhoOfferTheServiceBestRatedFirst() {
        assertThat(names(tuesdayCleaning)).containsExactly("Chetan", "Asha", "Bina");
    }

    @Test
    void quotesThePriceOfTheRequestedWindow() {
        assertThat(app.searchService.search(tuesdayCleaning))
                .filteredOn(match -> match.maid().name().equals("Asha"))
                .singleElement()
                .satisfies(match -> assertThat(match.quotedPrice()).isEqualByComparingTo("700.00"));
    }

    @Test
    void optionalFiltersNarrowTheResults() {
        assertThat(names(tuesdayCleaning.withMinRating(4.5))).containsExactly("Chetan", "Asha");
        assertThat(names(tuesdayCleaning.withMaxHourlyRate(new BigDecimal("300")))).containsExactly("Chetan", "Bina");
        assertThat(names(tuesdayCleaning.withGenderPreference(Gender.FEMALE))).containsExactly("Asha", "Bina");
        assertThat(names(tuesdayCleaning.withRequiredSkills(Set.of(Skill.COOKING)))).containsExactly("Asha");
    }

    @Test
    void maidAlreadyBookedForAnOverlappingSlotIsLeftOut() {
        app.bookScheduled(asha, "2027-01-05T11:00", "2027-01-05T13:00");

        assertThat(names(tuesdayCleaning)).containsExactly("Chetan", "Bina");
    }

    @Test
    void maidsNotWorkingInTheWindowAreLeftOut() {
        MaidSearchCriteria evening =
                MaidSearchCriteria.of("Indiranagar", Skill.CLEANING, slot("2027-01-05T19:00", "2027-01-05T21:00"));

        assertThat(names(evening)).isEmpty();
    }

    @Test
    void aNewFilterPlugsInWithoutChangingTheService() {
        List<MaidFilterStrategy> filters = new ArrayList<>(StandardMaidFilters.all());
        filters.add((maid, criteria) -> !maid.name().startsWith("C")); // e.g. a "blocked by this customer" rule
        MaidSearchService search = new MaidSearchService(app.maids, app.availability, filters);

        assertThat(search.search(tuesdayCleaning)).extracting(match -> match.maid().name())
                .containsExactly("Asha", "Bina");
    }
}
