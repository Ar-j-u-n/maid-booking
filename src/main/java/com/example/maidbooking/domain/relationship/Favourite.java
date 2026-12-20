package com.example.maidbooking.domain.relationship;

import java.time.Instant;
import java.util.Objects;

/** A professional a customer has marked as a favourite, to book again. */
public record Favourite(String customerId, String maidId, Instant addedAt) {

    public Favourite {
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(addedAt, "addedAt");
    }
}
