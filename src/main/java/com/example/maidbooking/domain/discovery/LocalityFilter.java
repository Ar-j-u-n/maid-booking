package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

/** Where: everyone in the city asked for, or (a search without a city) exactly the area asked for. */
public final class LocalityFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return criteria.coversPlaceOf(maid);
    }
}
