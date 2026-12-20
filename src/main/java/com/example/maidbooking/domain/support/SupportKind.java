package com.example.maidbooking.domain.support;

/**
 * What a customer reports about a visit. The first three are refunded at once ("instant refunds"); a quality
 * complaint and a damage claim are looked at by the support team. A visit can have one report about the visit
 * itself (any but DAMAGE) and one damage claim.
 */
public enum SupportKind {
    /** The professional didn't come: the visit is cancelled and refunded in full. */
    NO_SHOW(true),
    /** The professional did other work than was booked. */
    DIFFERENT_WORK(true),
    /** The professional left before the work was done. */
    NOT_FINISHED(true),
    /** Not happy with how the work was done: refund, Money credits or a repeat visit, once reviewed. */
    QUALITY(false),
    /** Something was damaged during the visit: covered up to the damage cover, once reviewed. */
    DAMAGE(false);

    private final boolean instant;

    SupportKind(boolean instant) {
        this.instant = instant;
    }

    /** Refunded in full as soon as it is reported (unless the customer has had too many instant refunds lately). */
    public boolean instant() {
        return instant;
    }

    /** About the visit and its price, as opposed to a damage claim; a visit has at most one of each. */
    public boolean aboutTheVisit() {
        return this != DAMAGE;
    }

    /** The customer has to say what happened. */
    public boolean needsDescription() {
        return this != NO_SHOW;
    }
}
