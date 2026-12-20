package com.example.maidbooking.domain.booking;

/**
 * Life cycle of one visit:
 * <pre>
 *   PENDING_PAYMENT --pay--> CONFIRMED --cancel--> CANCELLED
 *   PENDING_PAYMENT --cancel-----------------------> CANCELLED
 *   PENDING_PAYMENT --hold ran out-----------------> EXPIRED
 * </pre>
 * CANCELLED and EXPIRED are final. PENDING_PAYMENT and CONFIRMED hold the maid's slot (an unpaid hold
 * only until {@link Booking#holdExpiresAt()}).
 */
public enum OccurrenceStatus {
    PENDING_PAYMENT,
    CONFIRMED,
    CANCELLED,
    EXPIRED;

    public boolean canMoveTo(OccurrenceStatus target) {
        return switch (this) {
            case PENDING_PAYMENT -> target == CONFIRMED || target == CANCELLED || target == EXPIRED;
            case CONFIRMED -> target == CANCELLED;
            case CANCELLED, EXPIRED -> false;
        };
    }

    public boolean holdsSlot() {
        return this == PENDING_PAYMENT || this == CONFIRMED;
    }
}
