package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

public final class ServiceTypeFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return maid.offers(criteria.service());
    }
}
