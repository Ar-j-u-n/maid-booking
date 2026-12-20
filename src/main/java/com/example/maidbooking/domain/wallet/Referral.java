package com.example.maidbooking.domain.wallet;

import java.time.Instant;
import java.util.Objects;

/**
 * A friend ({@code refereeId}) who joined with {@code referrerId}'s code. The friend's reward is paid when the
 * code is used; the referrer's when the friend's first visit is completed ({@code rewardedAt}).
 */
public record Referral(String code, String referrerId, String refereeId, Instant claimedAt, Instant rewardedAt) {

    public Referral {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(referrerId, "referrerId");
        Objects.requireNonNull(refereeId, "refereeId");
        Objects.requireNonNull(claimedAt, "claimedAt");
    }

    public Referral rewarded(Instant at) {
        return new Referral(code, referrerId, refereeId, claimedAt, at);
    }
}
