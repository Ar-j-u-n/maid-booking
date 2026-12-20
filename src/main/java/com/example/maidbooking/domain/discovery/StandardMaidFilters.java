package com.example.maidbooking.domain.discovery;

import java.util.List;

/** The built-in filters, for wiring and tests. */
public final class StandardMaidFilters {

    private StandardMaidFilters() {
    }

    public static List<MaidFilterStrategy> all() {
        return List.of(
                new LocalityFilter(),
                new ServiceTypeFilter(),
                new MinRatingFilter(),
                new MaxPriceFilter(),
                new RequiredSkillsFilter(),
                new GenderPreferenceFilter());
    }
}
