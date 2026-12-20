package com.example.maidbooking.infrastructure;

import static com.example.maidbooking.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.infrastructure.auth.HmacTokenCodec;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class HmacTokenCodecTest {

    private static final String SECRET = "a-test-secret-that-is-long-enough-1234";
    private final HmacTokenCodec codec = new HmacTokenCodec(SECRET);
    private final TokenCodec.Claims claims =
            new TokenCodec.Claims("s1", "a1", Role.PARTNER, NOW.plus(Duration.ofDays(30)));

    @Test
    void readsBackWhatItIssued() {
        String token = codec.issue(claims);
        assertThat(token.split("\\.")).hasSize(3);
        assertThat(codec.read(token, NOW)).contains(claims);
    }

    @Test
    void rejectsAlteredForeignAndExpiredTokens() {
        String token = codec.issue(claims);
        String[] parts = token.split("\\.");
        String otherPayload = new HmacTokenCodec(SECRET).issue(
                new TokenCodec.Claims("s1", "a1", Role.ADMIN, claims.expiresAt())).split("\\.")[1];
        assertThat(codec.read(parts[0] + "." + otherPayload + "." + parts[2], NOW)).isEmpty();
        assertThat(new HmacTokenCodec("another-secret-that-is-long-enough-99").read(token, NOW)).isEmpty();
        assertThat(codec.read(token, claims.expiresAt())).isEmpty();
        assertThat(codec.read("not.a.token", NOW)).isEmpty();
        assertThat(codec.read(null, NOW)).isEmpty();
        assertThatThrownBy(() -> new HmacTokenCodec("short")).isInstanceOf(IllegalArgumentException.class);
    }
}
