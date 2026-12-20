package com.example.maidbooking.domain.account;

/** Who an account belongs to. Each app signs in with its own role; one mobile number can hold one of each. */
public enum Role {
    CUSTOMER,
    PARTNER,
    ADMIN
}
