package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.ValidationException;

/**
 * Who the visit is for and where. Optional on a booking (the ops console books without it); when given,
 * every field is checked. The mobile number is stored as its bare 10 digits. {@code lat} and {@code lng} are the
 * address's map point when the customer placed one (both or neither): the customer's map while their professional is
 * on the way, and directions for the professional.
 */
public record CustomerDetails(String name, String mobile, String address, Double lat, Double lng) {

    public CustomerDetails(String name, String mobile, String address) {
        this(name, mobile, address, null, null);
    }

    public CustomerDetails {
        name = name == null ? "" : name.trim();
        if (name.length() < 2 || name.length() > 60) {
            throw new ValidationException("customer.name must be 2 to 60 characters");
        }
        if (name.chars().anyMatch(Character::isDigit)) {
            throw new ValidationException("customer.name can't contain digits");
        }
        mobile = MobileNumbers.normalize(mobile, "customer.mobile");
        address = address == null ? "" : address.trim();
        if (address.length() < 10 || address.length() > 300) {
            throw new ValidationException("customer.address must be 10 to 300 characters (flat, building and street)");
        }
        if ((lat == null) != (lng == null)) {
            throw new ValidationException("customer.lat and customer.lng come together");
        }
        if (lat != null && (lat < -90 || lat > 90 || lng < -180 || lng > 180 || lat.isNaN() || lng.isNaN())) {
            throw new ValidationException("customer.lat must be -90 to 90 and customer.lng -180 to 180");
        }
    }
}
