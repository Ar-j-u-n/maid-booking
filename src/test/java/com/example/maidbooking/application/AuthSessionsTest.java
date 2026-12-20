package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.domain.integrity.IntegrityPolicy;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.infrastructure.integrity.NotConfiguredAttestationVerifier;
import com.example.maidbooking.infrastructure.auth.HmacTokenCodec;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.infrastructure.persistence.InMemoryMaidRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryOtpRepository;
import com.example.maidbooking.infrastructure.persistence.InMemorySessionRepository;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sessions behind sign-in: stored by hash, last use recorded sparingly, ended ones forgotten. */
class AuthSessionsTest {

    private static final String SECRET = "a-test-secret-that-is-at-least-32-bytes-long";

    private static final ClientInfo PHONE = ClientInfo.of("customer", "1.0", "1", "android", "15",
            "samsung SM-S911B", "en-IN", "Asia/Kolkata", "0b5c3b1e-7a52-4c8e-9f0a-2d6e8c4b1a37");
    private static final ClientInfo UPDATED = ClientInfo.of("customer", "1.1", "2", "android", "15",
            "samsung SM-S911B", "en-IN", "Asia/Kolkata", "0b5c3b1e-7a52-4c8e-9f0a-2d6e8c4b1a37");

    private MutableClock clock;
    private InMemorySessionRepository sessions;
    private InMemoryAuditLog auditLog;
    private TokenCodec tokens;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Fixtures.NOW);
        sessions = new InMemorySessionRepository();
        tokens = new HmacTokenCodec(SECRET);
        auditLog = new InMemoryAuditLog();
        auth = authWith(IntegrityPolicy.parse(Map.of()));
    }

    private AuthService authWith(IntegrityPolicy policy) {
        AuditTrail audit = new AuditTrail(auditLog, clock);
        return new AuthService(new InMemoryAccountRepository(), new InMemoryOtpRepository(), sessions,
                new InMemoryMaidRepository(), (role, mobile, code) -> { }, tokens, audit,
                new IntegrityGuard(policy, new NotConfiguredAttestationVerifier(), audit), clock,
                new AuthService.Settings(Duration.ofMinutes(5), Duration.ofSeconds(30), 5, Duration.ofDays(30),
                        "123456"));
    }

    private String signIn(String mobile) {
        return signIn(Role.CUSTOMER, mobile, ClientInfo.UNKNOWN);
    }

    private String signIn(Role role, String mobile, ClientInfo client) {
        AuthService.CodeSent sent = auth.requestCode(role, mobile);
        return auth.verify(sent.challengeId(), "123456", client, null).token();
    }

    private Session sessionOf(String token) {
        return sessions.findById(auth.authenticate(token, ClientInfo.UNKNOWN).sessionId()).orElseThrow();
    }

    @Test
    void theSessionKeepsThePhoneItWasOpenedOnAndItsLatestDetailsAtMostEveryFewMinutes() {
        String token = signIn(Role.CUSTOMER, "9876500021", PHONE);
        assertThat(sessionOf(token).client()).isEqualTo(PHONE);

        // An updated app within the five minutes isn't written yet; after them it is.
        auth.authenticate(token, UPDATED);
        assertThat(sessionOf(token).client().version()).isEqualTo("1.0");
        clock.advance(AuthService.SEEN_EVERY);
        auth.authenticate(token, UPDATED);
        assertThat(sessionOf(token).client()).isEqualTo(UPDATED);

        // A request that says nothing about itself (a web page, an old build) leaves the details alone.
        clock.advance(AuthService.SEEN_EVERY);
        auth.authenticate(token, ClientInfo.UNKNOWN);
        assertThat(sessionOf(token).client()).isEqualTo(UPDATED);
        assertThat(sessionOf(token).lastSeenAt()).isEqualTo(clock.instant());
    }

    @Test
    void aProfessionalsSignInIsRecordedForTheIntegrityPolicyAndRefusedWhenItBlocks() {
        auth = authWith(IntegrityPolicy.parse(Map.of("partner-sign-in", "record")));
        signIn(Role.PARTNER, "9876500022", PHONE);
        signIn(Role.CUSTOMER, "9876500023", PHONE);
        assertThat(auditLog.recent(10, null, null)).filteredOn(e -> e.action().equals("DEVICE_CHECKED"))
                .singleElement()
                .satisfies(e -> assertThat(e.detail()).containsEntry("action", "partner-sign-in")
                        .containsEntry("outcome", "MISSING").containsEntry("refused", "false"));

        auth = authWith(IntegrityPolicy.parse(Map.of("partner-sign-in", "block")));
        AuthService.CodeSent sent = auth.requestCode(Role.PARTNER, "9876500024");
        assertThatThrownBy(() -> auth.verify(sent.challengeId(), "123456", PHONE, null))
                .isInstanceOfSatisfying(ForbiddenException.class,
                        e -> assertThat(e.code()).isEqualTo("DEVICE_CHECK_FAILED"));
    }

    @Test
    void theTokensSecretIsNeverTheStoredIdOnlyItsHashIs() {
        String token = signIn("9876500001");
        String secret = tokens.read(token, clock.instant()).orElseThrow().sessionSecret();

        assertThat(sessions.findById(secret)).isEmpty();
        assertThat(sessions.findById(Session.idFor(secret))).isPresent();
        assertThat(auth.authenticate(token, ClientInfo.UNKNOWN).sessionId()).isEqualTo(Session.idFor(secret));
    }

    @Test
    void lastUseIsWrittenAtMostOncePerFewMinutesAndNeverExtendsTheSession() {
        String token = signIn("9876500002");
        String id = auth.authenticate(token, ClientInfo.UNKNOWN).sessionId();
        Session opened = sessions.findById(id).orElseThrow();

        clock.advance(Duration.ofMinutes(2));
        auth.authenticate(token, ClientInfo.UNKNOWN);
        assertThat(sessions.findById(id).orElseThrow().lastSeenAt()).isEqualTo(Fixtures.NOW);

        clock.advance(AuthService.SEEN_EVERY);
        auth.authenticate(token, ClientInfo.UNKNOWN);
        Session seen = sessions.findById(id).orElseThrow();
        assertThat(seen.lastSeenAt()).isEqualTo(clock.instant());
        assertThat(seen.expiresAt()).isEqualTo(opened.expiresAt());
    }

    @Test
    void aSessionPastItsThirtyDaysIsRefused() {
        String token = signIn("9876500003");
        clock.advance(Duration.ofDays(30));

        assertThatThrownBy(() -> auth.authenticate(token, ClientInfo.UNKNOWN))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void aStaleCopySavedAfterSignOutDoesNotBringTheSessionBack() {
        String token = signIn("9876500004");
        Principal me = auth.authenticate(token, ClientInfo.UNKNOWN);
        Session before = sessions.findById(me.sessionId()).orElseThrow();
        auth.signOut(me);

        sessions.save(before.seen(clock.instant(), ClientInfo.UNKNOWN));

        assertThat(sessions.findById(me.sessionId()).orElseThrow().revokedAt()).isNotNull();
        assertThatThrownBy(() -> auth.authenticate(token, ClientInfo.UNKNOWN))
                .isInstanceOfSatisfying(UnauthorizedException.class,
                        e -> assertThat(e.code()).isEqualTo("SESSION_ENDED"));
    }

    @Test
    void endedSessionsAreForgottenAndOpenOnesKept() {
        String signedOut = signIn("9876500005");
        auth.signOut(auth.authenticate(signedOut, ClientInfo.UNKNOWN));
        String open = signIn("9876500006");
        String deleted = signIn("9876500007");
        auth.signOutEverywhere(auth.authenticate(deleted, ClientInfo.UNKNOWN).accountId());

        assertThat(auth.forgetEndedSessions()).isEqualTo(2);
        assertThat(auth.authenticate(open, ClientInfo.UNKNOWN)).isNotNull();

        clock.advance(Duration.ofDays(31));
        assertThat(auth.forgetEndedSessions()).isEqualTo(1);
    }
}
