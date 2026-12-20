package com.example.maidbooking.domain.account;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A person who signs in: a customer, a professional (linked to their {@code maidId} once they have applied) or
 * an admin.
 * Deleting an account removes its personal data but keeps the id, which bookings and payments refer to.
 */
public record Account(
        String id,
        Role role,
        String mobile,
        String name,
        String email,
        String maidId,
        AccountStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {

    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    public Account {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        updatedAt = updatedAt == null ? createdAt : updatedAt;
        if (status != AccountStatus.DELETED) {
            mobile = MobileNumbers.normalize(mobile, "mobile");
        }
        name = cleanName(name);
        email = cleanEmail(email);
        // A partner who has signed up but not applied yet has no professional profile.
        if (role != Role.PARTNER || (maidId != null && maidId.isBlank())) {
            maidId = null;
        }
    }

    public static Account register(Role role, String mobile, String maidId, Instant now) {
        return new Account(UUID.randomUUID().toString(), role, mobile, null, null, maidId, AccountStatus.ACTIVE,
                now, now, null);
    }

    public boolean isActive() {
        return status == AccountStatus.ACTIVE;
    }

    public Account withProfile(String newName, String newEmail, Instant now) {
        requireNotDeleted();
        return new Account(id, role, mobile, newName, newEmail, maidId, status, createdAt, now, deletedAt);
    }

    /** A partner's account linked to the profile they applied with. */
    public Account withMaid(String newMaidId, Instant now) {
        requireNotDeleted();
        if (role != Role.PARTNER) {
            throw new ValidationException("Only a partner account has a professional profile");
        }
        return new Account(id, role, mobile, name, email, newMaidId, status, createdAt, now, deletedAt);
    }

    public Account withStatus(AccountStatus newStatus, Instant now) {
        requireNotDeleted();
        if (newStatus == AccountStatus.DELETED) {
            return delete(now);
        }
        return new Account(id, role, mobile, name, email, maidId, newStatus, createdAt, now, deletedAt);
    }

    /** Removes the number, name and email. The account can never sign in again. */
    public Account delete(Instant now) {
        requireNotDeleted();
        return new Account(id, role, null, null, null, maidId, AccountStatus.DELETED, createdAt, now, now);
    }

    private void requireNotDeleted() {
        if (status == AccountStatus.DELETED) {
            throw new InvalidStateTransitionException("Account " + id + " is deleted", "ACCOUNT_DELETED");
        }
    }

    private static String cleanName(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() < 2 || trimmed.length() > 60 || trimmed.chars().anyMatch(Character::isDigit)) {
            throw new ValidationException("name must be 2 to 60 characters, without digits");
        }
        return trimmed;
    }

    private static String cleanEmail(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim().toLowerCase();
        if (trimmed.length() > 120 || !EMAIL.matcher(trimmed).matches()) {
            throw new ValidationException("email is not a valid address");
        }
        return trimmed;
    }
}
