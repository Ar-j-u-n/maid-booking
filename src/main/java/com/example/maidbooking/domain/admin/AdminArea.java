package com.example.maidbooking.domain.admin;

import java.util.EnumSet;
import java.util.Set;

/**
 * A part of the admin portal, with who may read it and who may change it. This is the one place that says what each
 * {@link AdminRole} can do: the server enforces it on every admin endpoint (declared with {@code @Area}), and the
 * portal reads it from {@code GET /api/v1/admin/me} to show only what the admin can use.
 */
public enum AdminArea {
    /** Admin endpoints that don't name an area: everyone reads, operations change. */
    GENERAL(all(), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** Approving, editing, suspending and deleting professionals; their hours and prices. */
    PROFESSIONALS(all(), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** A professional's ID photo and references: personal documents, read only by those who review them. */
    DOCUMENTS(EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** Editing, suspending and deleting customer accounts. */
    CUSTOMERS(all(), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** Moving a booking to another professional. */
    BOOKINGS(all(), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** Notes on a booking. */
    BOOKING_NOTES(all(), all()),
    /** Cancelling a booking for the customer, with its refund. */
    BOOKING_CANCELLATIONS(all(), all()),
    /** Customers' reports (quality, damage, a visit that didn't happen): reading them and settling them. */
    SUPPORT_CASES(all(), all()),
    /** Adding or taking off a customer's Money, and other money corrections. */
    MONEY(all(), EnumSet.of(AdminRole.OWNER, AdminRole.FINANCE)),
    /** Prices, refunds, commission, Money and the Pass: the versioned rule set. */
    RULES(all(), EnumSet.of(AdminRole.OWNER, AdminRole.FINANCE)),
    /** Coupons. */
    COUPONS(all(), EnumSet.of(AdminRole.OWNER, AdminRole.FINANCE)),
    /** The services on sale, their lengths and base prices, city price factors. */
    CATALOGUE(all(), EnumSet.of(AdminRole.OWNER, AdminRole.OPERATIONS)),
    /** Who the admins are and what they can do. */
    ADMINS(EnumSet.of(AdminRole.OWNER), EnumSet.of(AdminRole.OWNER));

    private final Set<AdminRole> readers;
    private final Set<AdminRole> changers;

    AdminArea(Set<AdminRole> readers, Set<AdminRole> changers) {
        this.readers = Set.copyOf(readers);
        this.changers = Set.copyOf(changers);
    }

    public boolean canRead(AdminRole role) {
        return role != null && readers.contains(role);
    }

    public boolean canChange(AdminRole role) {
        return role != null && changers.contains(role);
    }

    private static Set<AdminRole> all() {
        return EnumSet.allOf(AdminRole.class);
    }
}
