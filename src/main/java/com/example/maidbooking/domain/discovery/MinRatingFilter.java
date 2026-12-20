package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

public final class MinRatingFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return criteria.minRating() == null || maid.rating() >= criteria.minRating();
    }
}
