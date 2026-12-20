package com.example.maidbooking.application;

import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Session;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Every revoked session closes its live-update streams at once ({@link LiveUpdates#endSession}). Saving is the one
 * place every revocation passes through (signing out, an account suspended or deleted), so none can forget to.
 */
public final class LiveSessionRepository implements SessionRepository {

    private final SessionRepository stored;
    private final LiveUpdates live;

    public LiveSessionRepository(SessionRepository stored, LiveUpdates live) {
        this.stored = stored;
        this.live = live;
    }

    @Override
    public Session save(Session session) {
        Session saved = stored.save(session);
        if (saved.revokedAt() != null) {
            live.endSession(saved.id());
        }
        return saved;
    }

    @Override
    public Optional<Session> findById(String id) {
        return stored.findById(id);
    }

    @Override
    public List<Session> findOpenByAccount(String accountId) {
        return stored.findOpenByAccount(accountId);
    }

    @Override
    public void markSeen(String id, Instant at, ClientInfo client) {
        stored.markSeen(id, at, client);
    }

    @Override
    public int deleteEnded(Instant now) {
        return stored.deleteEnded(now);
    }
}
