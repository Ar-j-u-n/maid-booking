package com.example.maidbooking.domain.rules;

import java.math.BigDecimal;

/**
 * What one visit costs, line by line. Prices include GST (all-inclusive), so {@code gstIncluded} is the part
 * of {@code visit + surcharge} that is tax, shown on the bill; it is never added on top. Tips go to the
 * professional in full, outside GST and commission.
 *
 * @param surchargeLabel why the surcharge applies; null when there is none
 */
public record PriceBreakdown(BigDecimal visit, BigDecimal surcharge, String surchargeLabel, BigDecimal tip,
                             BigDecimal total, int gstPercent, BigDecimal gstIncluded) {
}
