package com.example.maidbooking.domain.wallet;

/** Why money moved. Credits are positive entries, debits negative. */
public enum EntryType {
    /** Cash added with UPI or card (simulated). */
    TOP_UP,
    /** The bonus on a top-up. */
    TOP_UP_BONUS,
    /** A booking paid from the balance. */
    PAYMENT,
    /** Money back from a cancelled or declined visit. */
    REFUND,
    /** For the customer who referred a friend, after the friend's first visit. */
    REFERRAL_REWARD,
    /** For the friend who joined with a referral code. */
    WELCOME_REWARD,
    /** A correction by an admin, with a note. */
    ADJUSTMENT,
    /** A professional's earnings sent to their UPI (simulated). Kept in the professional's own payout ledger. */
    PAYOUT,
    /** A gift card added to Money as cash. */
    GIFT_CARD,
    /** A bonus from us when a visit we promised couldn't happen and the customer took Money instead of a refund. */
    GOODWILL
}
