package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.domain.account.AuditEntry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class InMemoryAuditLog implements AuditLog {

    private final List<AuditEntry> entries = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void append(AuditEntry entry) {
        entries.add(entry);
    }

    @Override
    public List<AuditEntry> recent(int limit, String targetId, String actorId) {
        synchronized (entries) {
            List<AuditEntry> newestFirst = new ArrayList<>(entries);
            Collections.reverse(newestFirst);
            return newestFirst.stream()
                    .filter(e -> targetId == null || targetId.equals(e.targetId()))
                    .filter(e -> actorId == null || actorId.equals(e.actorId()))
                    .limit(limit)
                    .toList();
        }
    }
}
