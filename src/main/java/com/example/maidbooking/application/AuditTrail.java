package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.domain.account.AuditEntry;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/** Writes who did what. {@code actor} is null for a request made without signing in. */
public final class AuditTrail {

    private final AuditLog log;
    private final Clock clock;

    public AuditTrail(AuditLog log, Clock clock) {
        this.log = log;
        this.clock = clock;
    }

    public void record(Principal actor, String action, String targetType, String targetId, Map<String, String> detail) {
        log.append(AuditEntry.of(clock.instant(), actor == null ? null : actor.accountId(),
                actor == null ? null : actor.role(), action, targetType, targetId, detail));
    }

    public void record(Principal actor, String action, String targetType, String targetId) {
        record(actor, action, targetType, targetId, Map.of());
    }

    public List<AuditEntry> recent(int limit, String targetId, String actorId) {
        return log.recent(Math.max(1, Math.min(limit, 500)), targetId, actorId);
    }
}
