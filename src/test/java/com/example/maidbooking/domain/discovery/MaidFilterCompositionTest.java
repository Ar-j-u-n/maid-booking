package com.example.maidbooking.domain.discovery;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MaidFilterCompositionTest {

    private final Maid asha = maid().build(); // Indiranagar, CLEANING+COOKING, 300/h, FEMALE, 4.5
    private final MaidSearchCriteria base =
            MaidSearchCriteria.of("indiranagar ", Skill.CLEANING, slot("2027-01-05T10:00", "2027-01-05T12:00"));
    private final MaidFilterStrategy standard = MaidFilterStrategy.allOf(StandardMaidFilters.all());

    @Test
    void optionalFiltersAcceptEveryoneWhenTheirCriterionIsAbsent() {
        assertThat(new MinRatingFilter().matches(asha, base)).isTrue();
        assertThat(new MaxPriceFilter().matches(asha, base)).isTrue();
        assertThat(new RequiredSkillsFilter().matches(asha, base)).isTrue();
        assertThat(new GenderPreferenceFilter().matches(asha, base)).isTrue();
        assertThat(standard.matches(asha, base)).isTrue();
    }

    @Test
    void localityMatchIgnoresCaseAndSurroundingSpaces() {
        assertThat(new LocalityFilter().matches(asha, base)).isTrue();
        assertThat(new LocalityFilter().matches(maid().locality("Koramangala").build(), base)).isFalse();
    }

    @Test
    void eachFilterCanRejectOnItsOwnAndTheCompositeRejectsIfAnyDoes() {
        MaidSearchCriteria pickier = base.withMinRating(4.8);
        MaidSearchCriteria cheaper = base.withMaxHourlyRate(new BigDecimal("250"));
        MaidSearchCriteria laundry = base.withRequiredSkills(Set.of(Skill.LAUNDRY));
        MaidSearchCriteria male = base.withGenderPreference(Gender.MALE);
        MaidSearchCriteria cooking = MaidSearchCriteria.of("Indiranagar", Skill.BABYSITTING, base.window());

        assertThat(standard.matches(asha, pickier)).isFalse();
        assertThat(standard.matches(asha, cheaper)).isFalse();
        assertThat(standard.matches(asha, laundry)).isFalse();
        assertThat(standard.matches(asha, male)).isFalse();
        assertThat(standard.matches(asha, cooking)).isFalse();
        assertThat(standard.matches(asha, base.withMinRating(4.5).withMaxHourlyRate(new BigDecimal("300"))
                .withRequiredSkills(Set.of(Skill.COOKING)).withGenderPreference(Gender.FEMALE))).isTrue();
    }

    @Test
    void andComposesTwoFilters() {
        MaidFilterStrategy rated = new MinRatingFilter();
        MaidFilterStrategy nameStartsWithB = (maid, criteria) -> maid.name().startsWith("B");

        assertThat(rated.and(nameStartsWithB).matches(asha, base)).isFalse();
        assertThat(rated.and(MaidFilterStrategy.acceptAll()).matches(asha, base)).isTrue();
    }

    @Test
    void emptyCompositeAcceptsEveryone() {
        assertThat(MaidFilterStrategy.allOf(java.util.List.of()).matches(asha, base)).isTrue();
    }
}
