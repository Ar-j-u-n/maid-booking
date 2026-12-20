package com.example.maidbooking.domain.partner;

import java.time.Instant;
import java.util.Objects;

/** Where a professional's payouts go: their UPI ID (payouts are simulated). */
public record PayoutAccount(String maidId, String upiId, Instant updatedAt) {

    public PayoutAccount {
        Objects.requireNonNull(maidId, "maidId");
        upiId = UpiId.clean(upiId);
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
