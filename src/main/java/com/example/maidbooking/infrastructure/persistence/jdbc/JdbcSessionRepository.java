package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Sessions in PostgreSQL (V2, V14, V15), shared by every server on the database and kept across restarts. The key is
 * the hash of the token's secret ({@code token_hash}); nothing stored can be turned back into a token. The phone's
 * details ({@link ClientInfo}) are columns of the same row (V15), so they go when the session does.
 */
public final class JdbcSessionRepository implements SessionRepository {

    private static final String CLIENT_COLUMNS = "client_app, client_version, client_build, client_platform,"
            + " client_os, client_device, client_locale, client_time_zone, install_id";
    private static final String COLUMNS =
            "token_hash, account_id, role, created_at, expires_at, revoked_at, last_seen_at, " + CLIENT_COLUMNS;

    private final JdbcTemplate jdbc;

    public JdbcSessionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Session save(Session session) {
        // A revocation is never undone: an older copy saved late keeps the stored revoked_at. The phone's details
        // are written with a new session and then only by markSeen.
        ClientInfo client = session.client();
        return jdbc.queryForObject("""
                insert into sessions (token_hash, account_id, role, created_at, expires_at, revoked, revoked_at,
                                      last_seen_at, client_app, client_version, client_build, client_platform,
                                      client_os, client_device, client_locale, client_time_zone, install_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (token_hash) do update set
                    revoked      = sessions.revoked or excluded.revoked,
                    revoked_at   = coalesce(sessions.revoked_at, excluded.revoked_at),
                    last_seen_at = greatest(sessions.last_seen_at, excluded.last_seen_at)
                returning\s""" + COLUMNS,
                JdbcSessionRepository::read,
                session.id(), session.accountId(), session.role().name(), at(session.createdAt()),
                at(session.expiresAt()), session.revokedAt() != null, at(session.revokedAt()),
                at(session.lastSeenAt()), client.app(), client.version(), client.build(), client.platform(),
                client.os(), client.device(), client.locale(), client.timeZone(), client.installId());
    }

    @Override
    public Optional<Session> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select " + COLUMNS + " from sessions where token_hash = ?", JdbcSessionRepository::read,
                id).stream().findFirst();
    }

    @Override
    public List<Session> findOpenByAccount(String accountId) {
        return jdbc.query("select " + COLUMNS + " from sessions where account_id = ? and not revoked",
                JdbcSessionRepository::read, accountId);
    }

    @Override
    public void markSeen(String id, Instant at, ClientInfo client) {
        if (client == null || !client.isKnown()) {
            jdbc.update("update sessions set last_seen_at = greatest(last_seen_at, ?) where token_hash = ?", at(at),
                    id);
            return;
        }
        jdbc.update("""
                update sessions set last_seen_at = greatest(last_seen_at, ?),
                    client_app = ?, client_version = ?, client_build = ?, client_platform = ?, client_os = ?,
                    client_device = ?, client_locale = ?, client_time_zone = ?, install_id = ?
                where token_hash = ?""",
                at(at), client.app(), client.version(), client.build(), client.platform(), client.os(),
                client.device(), client.locale(), client.timeZone(), client.installId(), id);
    }

    @Override
    public int deleteEnded(Instant now) {
        return jdbc.update("delete from sessions where revoked or expires_at <= ?", at(now));
    }

    private static Session read(ResultSet rs, int row) throws SQLException {
        return new Session(rs.getString("token_hash"), rs.getString("account_id"), Role.valueOf(rs.getString("role")),
                instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "revoked_at"),
                instant(rs, "last_seen_at"), client(rs));
    }

    private static ClientInfo client(ResultSet rs) throws SQLException {
        int build = rs.getInt("client_build");
        Integer buildOrNull = rs.wasNull() ? null : build;
        ClientInfo client = new ClientInfo(rs.getString("client_app"), rs.getString("client_version"), buildOrNull,
                rs.getString("client_platform"), rs.getString("client_os"), rs.getString("client_device"),
                rs.getString("client_locale"), rs.getString("client_time_zone"), rs.getString("install_id"));
        return client.isKnown() ? client : ClientInfo.UNKNOWN;
    }

    private static Timestamp at(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
