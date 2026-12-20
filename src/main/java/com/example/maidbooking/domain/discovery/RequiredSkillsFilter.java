package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

/** Extra skills the customer wants besides the main service, e.g. CLEANING plus COOKING. */
public final class RequiredSkillsFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return maid.skills().containsAll(criteria.requiredSkills());
    }
}
