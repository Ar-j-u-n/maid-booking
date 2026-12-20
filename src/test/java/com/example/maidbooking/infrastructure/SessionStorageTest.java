package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcSessionRepository;
import com.example.maidbooking.support.Fixtures;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Sessions on PostgreSQL, in a schema of their own (sessions_test): the V14 and V15 upgrades of sessions stored
 * before them, the phone each one keeps, and the repository's rules. Skipped when the local test database isn't
 * running ({@code TEST_DB_URL}).
 */
class SessionStorageTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");
    private static final String SCHEMA = "sessions_test";
    // Microseconds, as the database keeps them.
    private static final Instant NOW = Fixtures.NOW.truncatedTo(ChronoUnit.MICROS);

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;

    @BeforeEach
    void freshSchema() {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema if exists " + SCHEMA + " cascade");
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
        source = new DriverManagerDataSource(URL + "?currentSchema=" + SCHEMA, "maid", "maid");
        jdbc = new JdbcTemplate(source);
    }

    private void migrate(String target) {
        Flyway.configure().dataSource(source).schemas(SCHEMA).locations("classpath:db/migration").target(target)
                .load().migrate();
    }

    @Test
    void sessionsStoredBeforeV14AreHashedInPlaceSoTheirTokensStillWork() {
        migrate("13");
        String oldId = "6f1c2c1e-3a59-4c47-9d0e-6a1d2b7c9e10";
        jdbc.update("insert into sessions (id, account_id, revoked, data) values (?, 'acc-1', false, ?::jsonb)", oldId,
                "{\"id\":\"" + oldId + "\",\"accountId\":\"acc-1\",\"role\":\"CUSTOMER\","
                        + "\"createdAt\":\"2027-01-01T00:00:00Z\",\"expiresAt\":\"2027-01-31T00:00:00Z\"}");
        jdbc.update("insert into devices (token, platform, account_id, session_id, registered_at) "
                + "values ('push-1', 'ANDROID', 'acc-1', ?, now())", oldId);

        migrate("latest");

        // An old token's sid is the old id: looking it up the new way finds the session.
        Session upgraded = new JdbcSessionRepository(jdbc).findById(Session.idFor(oldId)).orElseThrow();
        assertThat(upgraded.accountId()).isEqualTo("acc-1");
        assertThat(upgraded.role()).isEqualTo(Role.CUSTOMER);
        assertThat(upgraded.expiresAt()).isEqualTo(Instant.parse("2027-01-31T00:00:00Z"));
        assertThat(upgraded.revokedAt()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from sessions where token_hash = ?", Integer.class, oldId))
                .isZero();
        assertThat(jdbc.queryForObject("select session_id from devices where token = 'push-1'", String.class))
                .isEqualTo(Session.idFor(oldId));
    }

    @Test
    void aSessionIsReadBackSeenRevokedForGoodAndForgottenOnceEnded() {
        migrate("latest");
        JdbcSessionRepository sessions = new JdbcSessionRepository(jdbc);
        Account account = Account.register(Role.CUSTOMER, "9876500011", null, NOW);
        Session open = sessions.save(Session.open(account, NOW, Duration.ofDays(30), ClientInfo.UNKNOWN).session());
        Session other = sessions.save(Session.open(account, NOW, Duration.ofDays(1), ClientInfo.UNKNOWN).session());

        assertThat(sessions.findById(open.id())).contains(open);
        assertThat(sessions.findOpenByAccount(account.id())).hasSize(2);

        sessions.markSeen(open.id(), NOW.plusSeconds(600), ClientInfo.UNKNOWN);
        assertThat(sessions.findById(open.id()).orElseThrow().lastSeenAt()).isEqualTo(NOW.plusSeconds(600));

        sessions.save(open.revoke(NOW.plusSeconds(700)));
        Session stale = sessions.save(open.seen(NOW.plusSeconds(800), ClientInfo.UNKNOWN));
        assertThat(stale.revokedAt()).isEqualTo(NOW.plusSeconds(700));
        assertThat(sessions.findOpenByAccount(account.id())).extracting(Session::id).containsExactly(other.id());

        // The revoked one goes at once; the other once it has expired.
        assertThat(sessions.deleteEnded(NOW.plusSeconds(900))).isEqualTo(1);
        assertThat(sessions.findById(open.id())).isEmpty();
        assertThat(sessions.deleteEnded(NOW.plus(Duration.ofDays(1)))).isEqualTo(1);
        assertThat(sessions.findById(other.id())).isEmpty();
    }

    @Test
    void thePhoneIsStoredWithItsSessionRefreshedWhenSeenAndDeletedWithIt() {
        migrate("latest");
        JdbcSessionRepository sessions = new JdbcSessionRepository(jdbc);
        ClientInfo pixel = ClientInfo.of("partner", "1.0", "3", "android", "15", "Google Pixel 8", "en-IN",
                "Asia/Kolkata", "1f0e5d4c-3b2a-4918-8776-655443322110");
        ClientInfo updated = ClientInfo.of("partner", "1.1", "4", "android", "16", "Google Pixel 8", "hi-IN",
                "Asia/Kolkata", "1f0e5d4c-3b2a-4918-8776-655443322110");
        Account account = Account.register(Role.PARTNER, "9876500012", null, NOW);
        Session open = sessions.save(Session.open(account, NOW, Duration.ofDays(30), pixel).session());
        assertThat(sessions.findById(open.id()).orElseThrow().client()).isEqualTo(pixel);

        sessions.markSeen(open.id(), NOW.plusSeconds(600), updated);
        assertThat(sessions.findById(open.id()).orElseThrow().client()).isEqualTo(updated);
        // A request that said nothing, and a revocation, leave the stored phone alone.
        sessions.markSeen(open.id(), NOW.plusSeconds(900), ClientInfo.UNKNOWN);
        sessions.save(open.revoke(NOW.plusSeconds(950)));
        Session stored = sessions.findById(open.id()).orElseThrow();
        assertThat(stored.client()).isEqualTo(updated);
        assertThat(stored.lastSeenAt()).isEqualTo(NOW.plusSeconds(900));

        // The sweep takes the phone's details with the session.
        sessions.deleteEnded(NOW.plusSeconds(1000));
        assertThat(jdbc.queryForObject("select count(*) from sessions where install_id = ?", Integer.class,
                pixel.installId())).isZero();
    }

    @Test
    void sessionsStoredBeforeV15KeepWorkingWithAnUnknownPhone() {
        migrate("14");
        jdbc.update("insert into sessions (token_hash, account_id, role, created_at, expires_at, revoked, last_seen_at)"
                + " values ('hash-1', 'acc-1', 'CUSTOMER', now(), now() + interval '1 day', false, now())");

        migrate("latest");

        assertThat(new JdbcSessionRepository(jdbc).findById("hash-1").orElseThrow().client())
                .isEqualTo(ClientInfo.UNKNOWN);
    }
}
