package com.example.maidbooking.domain.maid;

/**
 * Where a professional stands with the platform. Only APPROVED professionals appear to customers.
 *
 * <pre>
 *   APPLIED --approve--> APPROVED --suspend--> SUSPENDED --reinstate--> APPROVED
 *   APPLIED --reject---> REJECTED --approve--> APPROVED   (an admin may change their mind)
 *                        REJECTED --apply again--> APPLIED (the professional fixes the application)
 *   any of them --delete--> DELETED (final)
 * </pre>
 */
public enum PartnerStatus {
    /** Signed up in the partner app; waiting for an admin to review. */
    APPLIED,
    APPROVED,
    /** Turned down at review: not listed, and the partner app says so. */
    REJECTED,
    /** Taken off search by an admin; can't take jobs. */
    SUSPENDED,
    /** Account deleted: personal data removed, past jobs kept. */
    DELETED;

    public boolean canMoveTo(PartnerStatus target) {
        return switch (this) {
            case APPLIED -> target == APPROVED || target == REJECTED || target == DELETED;
            case APPROVED -> target == SUSPENDED || target == DELETED;
            case REJECTED -> target == APPROVED || target == APPLIED || target == DELETED;
            case SUSPENDED -> target == APPROVED || target == DELETED;
            case DELETED -> false;
        };
    }
}
