package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;

/**
 * The Pass: bought once, it pays the services of a few short visits. The customer still pays the fee, any
 * busy-time surcharge, GST, tips and boosts; the platform pays the professional the services' price.
 *
 * @param enabled      whether the Pass is sold; passes already bought keep working
 * @param price        what it costs, in rupees
 * @param visits       how many visits it pays for
 * @param validityDays how long it lasts from when it is bought
 * @param maxMinutes   the longest visit it pays for (the services' minutes added up)
 */
public record PassRules(boolean enabled, int price, int visits, int validityDays, int maxMinutes) {

    public PassRules {
        if (price < 1 || price > 10_000) {
            throw new ValidationException("The Pass must cost ₹1 to ₹10,000");
        }
        if (visits < 1 || visits > 30) {
            throw new ValidationException("A Pass covers 1 to 30 visits");
        }
        if (validityDays < 1 || validityDays > 365) {
            throw new ValidationException("A Pass lasts 1 to 365 days");
        }
        if (maxMinutes < 30 || maxMinutes > 240 || maxMinutes % 30 != 0) {
            throw new ValidationException("The longest visit a Pass covers must be 30 to 240 minutes, in steps of 30");
        }
    }

    /** Version 1: ₹165 for 3 visits of up to an hour, over 30 days. */
    public static PassRules standard() {
        return new PassRules(true, 165, 3, 30, 60);
    }

    public BigDecimal priceInRupees() {
        return BigDecimal.valueOf(price).setScale(2);
    }
}
