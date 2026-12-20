package com.example.maidbooking.application;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.shared.ForbiddenException;

/** The signed-in account behind a request. {@code maidId} is set for partners. */
public record Principal(String accountId, Role role, String maidId, String sessionId) {

    public boolean is(Role expected) {
        return role == expected;
    }

    public void require(Role expected) {
        if (role != expected) {
            throw new ForbiddenException("This needs a " + expected.name().toLowerCase() + " account", "WRONG_ROLE");
        }
    }

    /** Partners act only on their own professional record. */
    public void requireMaid(String targetMaidId) {
        require(Role.PARTNER);
        if (targetMaidId == null || !targetMaidId.equals(maidId)) {
            throw new ForbiddenException("You can only act on your own jobs and schedule", "NOT_YOURS");
        }
    }
}
