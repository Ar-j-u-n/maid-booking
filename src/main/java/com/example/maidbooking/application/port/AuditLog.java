package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.AuditEntry;
import java.util.List;

/** Append-only. */
public interface AuditLog {

    void append(AuditEntry entry);

    /** Newest first; {@code targetId} or {@code actorId} narrow it when not null. */
    List<AuditEntry> recent(int limit, String targetId, String actorId);
}
