package com.example.maidbooking.domain.release;

/** What an installed app should do about a newer release. */
public enum UpdateKind {
    /** It is the latest build. */
    NONE,
    /** A newer build is out; the app still works. Offer it, and let the person carry on. */
    SOFT,
    /** The build is below the lowest one still supported: the app must be updated before it can be used. */
    HARD
}
