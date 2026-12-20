package com.example.maidbooking.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** A session is stored by the hash of its token's secret, never by the secret. */
class SessionTest {

    private static final Instant NOW = Instant.parse("2027-01-04T03:30:00Z");
    private static final Account ACCOUNT = Account.register(Role.CUSTOMER, "9876500001", null, NOW);

    @Test
    void theIdIsTheSha256OfTheSecretInLowerCaseHex() {
        // The standard SHA-256 test vector.
        assertThat(Session.idFor("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void openingGivesARandomSecretAndKeepsOnlyItsHash() {
        Session.Opened one = Session.open(ACCOUNT, NOW, Duration.ofDays(30), ClientInfo.UNKNOWN);
        Session.Opened two = Session.open(ACCOUNT, NOW, Duration.ofDays(30), ClientInfo.UNKNOWN);

        assertThat(one.secret()).hasSizeGreaterThanOrEqualTo(43); // 256 random bits, base64url
        assertThat(one.secret()).isNotEqualTo(two.secret());
        assertThat(one.session().id()).isEqualTo(Session.idFor(one.secret())).isNotEqualTo(one.secret());
        assertThat(one.session().toString()).doesNotContain(one.secret());
        assertThat(one.toString()).doesNotContain(one.secret());
        assertThat(one.session().lastSeenAt()).isEqualTo(NOW);
        assertThat(one.session().expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void endsWhenRevokedOrExpired() {
        Session session = Session.open(ACCOUNT, NOW, Duration.ofDays(30), ClientInfo.UNKNOWN).session();

        assertThat(session.hasEndedBy(NOW.plus(Duration.ofDays(29)))).isFalse();
        assertThat(session.hasEndedBy(NOW.plus(Duration.ofDays(30)))).isTrue();
        assertThat(session.revoke(NOW).hasEndedBy(NOW)).isTrue();
        assertThat(session.revoke(NOW).revoke(NOW.plusSeconds(5)).revokedAt()).isEqualTo(NOW);
    }
}
