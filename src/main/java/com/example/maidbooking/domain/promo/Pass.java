package com.example.maidbooking.domain.promo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A Pass a customer bought: it pays the services of {@code visits} visits of up to {@code maxMinutes}, until
 * {@code expiresAt}. The terms are copied from the rules when it is bought, so later rule changes don't alter it.
 * How many visits are left is worked out from the customer's bookings, never stored.
 *
 * @param paymentReference the charge (or balance payment) that paid for it
 */
public record Pass(String id, String customerId, int visits, int maxMinutes, BigDecimal price, Instant purchasedAt,
                   Instant expiresAt, String method, String paymentReference) {

    public Pass {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(purchasedAt, "purchasedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public boolean liveAt(Instant now) {
        return now.isBefore(expiresAt);
    }
}
