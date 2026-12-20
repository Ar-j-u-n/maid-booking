package com.example.maidbooking.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Token buckets: a burst up to the limit, then one more each time a share of the window passes. */
class InMemoryRateLimiterTest {

    private Instant now = Instant.parse("2026-12-20T10:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final RateLimiter.Limit sixAMinute = new RateLimiter.Limit(6, Duration.ofMinutes(1));

    @Test
    void aBurstUpToTheLimitThenOneEveryTenSeconds() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock, 100);
        for (int i = 0; i < 6; i++) {
            assertThat(limiter.take("a", sixAMinute).allowed()).isTrue();
        }
        RateLimiter.Decision refused = limiter.take("a", sixAMinute);
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(10));
        assertThat(limiter.take("b", sixAMinute).allowed()).isTrue(); // keys are separate

        now = now.plusSeconds(10);
        assertThat(limiter.take("a", sixAMinute).allowed()).isTrue();
        assertThat(limiter.take("a", sixAMinute).allowed()).isFalse();
    }

    @Test
    void idleClientsAreForgottenSoMemoryStaysBounded() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter(clock, 100);
        for (int i = 0; i < 50; i++) {
            limiter.take("client-" + i, sixAMinute);
        }
        assertThat(limiter.size()).isEqualTo(50);
        now = now.plusSeconds(60);
        limiter.sweep(now.getEpochSecond() * 1_000_000_000L);
        assertThat(limiter.size()).isZero();
    }
}
