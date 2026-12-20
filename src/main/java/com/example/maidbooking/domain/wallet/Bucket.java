package com.example.maidbooking.domain.wallet;

/** Cash (top-ups, refunds) never expires; bonus (offers, rewards) expires and is spent first. */
public enum Bucket {
    CASH,
    BONUS
}
