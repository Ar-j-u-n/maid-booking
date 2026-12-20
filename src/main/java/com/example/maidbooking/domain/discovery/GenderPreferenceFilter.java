package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

public final class GenderPreferenceFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return criteria.genderPreference() == null || maid.gender() == criteria.genderPreference();
    }
}
