package com.example.maidbooking.domain.booking;

/**
 * What happened at the door, apart from payment status:
 * <pre>
 *   SCHEDULED --start (customer's code)--> IN_PROGRESS --complete--> COMPLETED
 * </pre>
 * A visit that is IN_PROGRESS or COMPLETED can no longer be cancelled.
 */
public enum VisitStatus {
    SCHEDULED,
    IN_PROGRESS,
    COMPLETED
}
