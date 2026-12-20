package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.booking.CustomerDetails;

/**
 * Who the visit is for and where, with the address's optional map point. Checked by {@link CustomerDetails}, so errors
 * name the bad field.
 */
public record CustomerDto(String name, String mobile, String address, Double lat, Double lng) {

    public CustomerDetails toDomain() {
        return new CustomerDetails(name, mobile, address, lat, lng);
    }

    public static CustomerDto from(CustomerDetails details) {
        return details == null ? null
                : new CustomerDto(details.name(), details.mobile(), details.address(), details.lat(), details.lng());
    }
}
