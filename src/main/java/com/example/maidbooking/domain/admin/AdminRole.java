package com.example.maidbooking.domain.admin;

/**
 * What an admin may do in the portal. Every admin can read almost everything (see {@link AdminArea}); a role says
 * which areas they can change.
 */
public enum AdminRole {
    /** Everything, including who the admins are. */
    OWNER("Owner", "Everything, including adding and removing admins."),
    /** Professionals, customers and bookings. */
    OPERATIONS("Operations", "Professionals, customers, bookings and the catalogue."),
    /** Money, prices, coupons, refunds and payouts. */
    FINANCE("Finance", "Money, prices and rules, coupons and refunds."),
    /** Reads everything; adds notes and cancels bookings for customers. */
    SUPPORT("Support", "Reads everything; adds booking notes and cancels bookings.");

    private final String label;
    private final String description;

    AdminRole(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }
}
