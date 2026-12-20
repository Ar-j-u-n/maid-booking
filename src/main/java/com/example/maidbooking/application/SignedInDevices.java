package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * An account's signed-in devices, for the admin portal: one per open session, with what the app last said about the
 * phone, and a way to sign one of them out. Customers and professionals alike, by account id.
 */
public final class SignedInDevices {

    /**
     * One signed-in device.
     *
     * @param id         the session's {@link Session#handle()}: enough to sign it out, never enough to use it
     * @param client     what the app last said about itself and the phone ({@link ClientInfo#UNKNOWN} for an old app)
     * @param signedInAt when the session was opened
     * @param lastSeenAt its last recorded use (written at most every few minutes)
     */
    public record Device(String id, ClientInfo client, Instant signedInAt, Instant lastSeenAt) {
    }

    private final AccountRepository accounts;
    private final SessionRepository sessions;
    private final AuditTrail audit;
    private final Clock clock;

    public SignedInDevices(AccountRepository accounts, SessionRepository sessions, AuditTrail audit, Clock clock) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    /** The account's sessions that are still valid, most recently used first. 404 for an unknown account. */
    public List<Device> of(String accountId) {
        requireAccount(accountId);
        Instant now = clock.instant();
        return sessions.findOpenByAccount(accountId).stream()
                .filter(session -> session.isValidAt(now))
                .sorted(Comparator.comparing(Session::lastSeenAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(session -> new Device(session.handle(), session.client(), session.createdAt(),
                        session.lastSeenAt()))
                .toList();
    }

    /**
     * Signs one device out: its session is revoked, so its next request gets 401 {@code SESSION_ENDED} and its live
     * stream closes. Audited as {@code SESSION_REVOKED}. Returns the devices left. 404 if the account has no open
     * session with that id (already signed out, or never theirs).
     */
    public List<Device> signOut(Principal admin, String accountId, String deviceId) {
        requireAccount(accountId);
        Session session = sessions.findOpenByAccount(accountId).stream()
                .filter(open -> open.handle().equals(deviceId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Signed-in device", deviceId));
        sessions.save(session.revoke(clock.instant()));
        ClientInfo client = session.client();
        audit.record(admin, "SESSION_REVOKED", "account", accountId, Map.of(
                "device", client.device() == null ? "unknown" : client.device(),
                "app", client.app() == null ? "unknown" : client.app()));
        return of(accountId);
    }

    private void requireAccount(String accountId) {
        accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account", accountId));
    }
}
