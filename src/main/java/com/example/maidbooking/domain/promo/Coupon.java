package com.example.maidbooking.domain.promo;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A code customers type (or pick) at checkout to take money off a visit's services. The platform pays for it, so
 * the professional is paid as if it weren't there. Set up in the admin portal; never deleted, only switched off.
 *
 * @param code             what the customer types: 3 to 20 capital letters and digits, unique
 * @param title            the offer in a few words, e.g. "50% off your first visit"
 * @param description      what it's for, for the customer
 * @param kind             PERCENT of the services' price, or a FLAT amount
 * @param amount           the percent (1 to 90) or the rupees (1 to 5,000)
 * @param maxDiscount      for PERCENT, the most it takes off in rupees; null for no limit
 * @param minOrder         the smallest services' total it works on, in rupees (0 for any)
 * @param validFrom        when it starts working; null for now
 * @param validUntil       when it stops; null for no end
 * @param firstBookingOnly only for customers who haven't had a paid visit yet
 * @param perCustomer      how many visits one customer can use it on (at least 1)
 * @param active           switched on in the portal
 */
public record Coupon(String code, String title, String description, Kind kind, int amount, Integer maxDiscount,
                     int minOrder, Instant validFrom, Instant validUntil, boolean firstBookingOnly, int perCustomer,
                     boolean active, Instant createdAt, String createdBy) {

    public enum Kind { PERCENT, FLAT }

    public Coupon {
        Objects.requireNonNull(createdAt, "createdAt");
        code = code == null ? null : code.strip().toUpperCase(java.util.Locale.ROOT);
        title = title == null ? "" : title.strip();
        description = description == null ? "" : description.strip();
        Map<String, String> errors = new LinkedHashMap<>();
        if (code == null || !code.matches("[A-Z0-9]{3,20}")) {
            errors.put("code", "Use 3 to 20 capital letters and digits");
        }
        if (title.length() < 3 || title.length() > 60) {
            errors.put("title", "Give it a title of 3 to 60 characters");
        }
        if (description.length() > 200) {
            errors.put("description", "Keep the description to 200 characters");
        }
        if (kind == null) {
            errors.put("kind", "Pick percent or a flat amount");
        } else if (kind == Kind.PERCENT && (amount < 1 || amount > 90)) {
            errors.put("amount", "A percent off must be 1 to 90");
        } else if (kind == Kind.FLAT && (amount < 1 || amount > 5_000)) {
            errors.put("amount", "A flat amount must be ₹1 to ₹5,000");
        }
        if (maxDiscount != null && (maxDiscount < 1 || maxDiscount > 5_000)) {
            errors.put("maxDiscount", "The most it takes off must be ₹1 to ₹5,000, or left empty");
        }
        if (minOrder < 0 || minOrder > 50_000) {
            errors.put("minOrder", "The smallest order must be ₹0 to ₹50,000");
        }
        if (validFrom != null && validUntil != null && !validUntil.isAfter(validFrom)) {
            errors.put("validUntil", "It must end after it starts");
        }
        if (perCustomer < 1 || perCustomer > 50) {
            errors.put("perCustomer", "Each customer can use it 1 to 50 times");
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        if (kind == Kind.FLAT) {
            maxDiscount = null;
        }
    }

    /** Whether it works at {@code now} (switched on and inside its dates). */
    public boolean liveAt(Instant now) {
        return active && (validFrom == null || !now.isBefore(validFrom))
                && (validUntil == null || now.isBefore(validUntil));
    }

    /** What it takes off a services' total of {@code itemTotal}: never more than the total itself. */
    public BigDecimal discountOn(BigDecimal itemTotal) {
        BigDecimal off = switch (kind) {
            case FLAT -> BigDecimal.valueOf(amount);
            case PERCENT -> {
                BigDecimal percent = itemTotal.multiply(BigDecimal.valueOf(amount))
                        .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN);
                yield maxDiscount == null ? percent : percent.min(BigDecimal.valueOf(maxDiscount));
            }
        };
        return off.min(itemTotal).setScale(2);
    }

    /** The conditions in one line, e.g. "Up to ₹100 off. On orders of ₹299 or more. First visit only." */
    public String conditions() {
        StringBuilder text = new StringBuilder();
        if (kind == Kind.PERCENT && maxDiscount != null) {
            text.append("Up to ₹").append(maxDiscount).append(" off. ");
        }
        if (minOrder > 0) {
            text.append("On services of ₹").append(minOrder).append(" or more. ");
        }
        if (firstBookingOnly) {
            text.append("First visit only. ");
        } else if (perCustomer > 1) {
            text.append("Use it on up to ").append(perCustomer).append(" visits. ");
        } else {
            text.append("Once per customer. ");
        }
        return text.toString().strip();
    }
}
