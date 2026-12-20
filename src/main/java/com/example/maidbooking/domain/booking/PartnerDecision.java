package com.example.maidbooking.domain.booking;

/**
 * The professional's answer to a booking:
 * <pre>
 *   PENDING --accept--> ACCEPTED   (only once something is paid)
 *   PENDING --decline-> DECLINED   (live visits are cancelled and refunded in full)
 * </pre>
 * ACCEPTED and DECLINED are final. Visits can only start once the booking is ACCEPTED.
 */
public enum PartnerDecision {
    PENDING,
    ACCEPTED,
    DECLINED
}
