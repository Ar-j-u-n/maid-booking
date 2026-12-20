package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.Role;
import java.time.Instant;

/** An account as its owner (or an admin) sees it. {@code professional} is set for partners. */
public record AccountResponse(
        String id,
        Role role,
        String mobile,
        String name,
        String email,
        AccountStatus status,
        Instant createdAt,
        MaidResponse professional) {
}
