package com.example.maidbooking.domain.account;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One line in the audit log: who did what to which record, and when. {@code actorId} is null for requests
 * made without signing in (allowed only while sign-in isn't enforced).
 */
public record AuditEntry(
        String id,
        Instant at,
        String actorId,
        Role actorRole,
        String action,
        String targetType,
        String targetId,
        Map<String, String> detail) {

    public AuditEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(action, "action");
        detail = detail == null ? Map.of() : Map.copyOf(detail);
    }

    public static AuditEntry of(Instant at, String actorId, Role actorRole, String action, String targetType,
                                String targetId, Map<String, String> detail) {
        return new AuditEntry(UUID.randomUUID().toString(), at, actorId, actorRole, action, targetType, targetId,
                detail);
    }
}
