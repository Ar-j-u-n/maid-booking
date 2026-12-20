package com.example.maidbooking.domain.admin;

import java.time.Instant;
import java.util.Objects;

/** An admin account's role, and who last set it. Kept apart from the account itself. */
public record AdminMember(String accountId, AdminRole role, String setBy, Instant setAt) {

    public AdminMember {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(setAt, "setAt");
    }
}
