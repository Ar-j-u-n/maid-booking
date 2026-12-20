package com.example.maidbooking.application;

import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import java.util.ArrayList;
import java.util.List;

/** How a saved address reads in the apps: a title ("Home", or the customer's own name) and one line. */
public final class AddressText {

    private AddressText() {
    }

    /** Home, Work, or for Other the customer's own name for it when they gave one. */
    public static String title(Address address) {
        return switch (address.label()) {
            case HOME -> "Home";
            case WORK -> "Work";
            case OTHER -> address.name() != null ? address.name() : "Other";
        };
    }

    /** {@code Flat 3, 7 Lake View Road, Adyar, Chennai}. */
    public static String subtitle(Address address) {
        List<String> parts = new ArrayList<>();
        parts.add(address.house());
        if (address.street() != null) {
            parts.add(address.street());
        }
        parts.add(address.area());
        Cities.byId(address.city()).map(City::name).ifPresent(parts::add);
        return String.join(", ", parts);
    }
}
