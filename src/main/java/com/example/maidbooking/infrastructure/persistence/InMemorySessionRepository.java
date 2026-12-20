package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Session;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Sessions in the process (the memory profile): gone on restart, and not shared with other servers. */
public final class InMemorySessionRepository implements SessionRepository {

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    @Override
    public Session save(Session session) {
        // As in the database: a revoked session stays revoked whatever an older copy says, and only markSeen
        // changes the phone details.
        return sessions.merge(session.id(), session, (stored, incoming) -> {
            Session kept = new Session(incoming.id(), incoming.accountId(), incoming.role(), incoming.createdAt(),
                    incoming.expiresAt(), incoming.revokedAt(), incoming.lastSeenAt(), stored.client());
            return stored.revokedAt() != null && kept.revokedAt() == null ? kept.revoke(stored.revokedAt()) : kept;
        });
    }

    @Override
    public Optional<Session> findById(String id) {
        return Optional.ofNullable(id == null ? null : sessions.get(id));
    }

    @Override
    public List<Session> findOpenByAccount(String accountId) {
        return sessions.values().stream()
                .filter(s -> s.accountId().equals(accountId) && s.revokedAt() == null)
                .toList();
    }

    @Override
    public void markSeen(String id, Instant at, ClientInfo client) {
        sessions.computeIfPresent(id, (key, stored) -> stored.seen(at, client));
    }

    @Override
    public int deleteEnded(Instant now) {
        int before = sessions.size();
        sessions.values().removeIf(s -> s.hasEndedBy(now));
        return before - sessions.size();
    }
}
