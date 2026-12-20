package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Session;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Signed-in sessions, by id: the SHA-256 of the secret in the token ({@link Session#idFor}), never the token.
 * Saving a revoked session never brings it back: once revoked, a session stays revoked.
 */
public interface SessionRepository {

    /** Stores a new session, or the revocation of a stored one. The stored phone details change only in {@link #markSeen}. */
    Session save(Session session);

    Optional<Session> findById(String id);

    /** Sessions of this account that have not been revoked. */
    List<Session> findOpenByAccount(String accountId);

    /**
     * Records that a request from {@code client} used the session at {@code at}, as {@link Session#seen} does: a
     * client that said nothing about itself leaves the stored details alone. Changes nothing else, so it can't undo
     * a revocation.
     */
    void markSeen(String id, Instant at, ClientInfo client);

    /** Forgets sessions that were revoked or had expired by {@code now}, with their phone details; how many. */
    int deleteEnded(Instant now);
}
