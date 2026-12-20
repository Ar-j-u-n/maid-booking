package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;

/** Compares the maid's hourly rate for the searched service with the customer's maximum hourly rate. */
public final class MaxPriceFilter implements MaidFilterStrategy {

    @Override
    public boolean matches(Maid maid, MaidSearchCriteria criteria) {
        return criteria.maxHourlyRate() == null
                || maid.pricing().rateFor(criteria.service()).compareTo(criteria.maxHourlyRate()) <= 0;
    }
}
