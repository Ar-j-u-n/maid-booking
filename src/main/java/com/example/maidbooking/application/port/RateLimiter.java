package com.example.maidbooking.application.port;

import java.time.Duration;
import java.util.Objects;

/**
 * Counts requests per key (a client's address, an account) against a {@link Limit}. The in-memory one counts per
 * server; with several servers behind a load balancer each allows the limit on its own, so a shared store (Redis,
 * PostgreSQL) would replace it to make the limit global.
 */
public interface RateLimiter {

    /** At most {@code requests} per {@code window}, as a token bucket: bursts up to {@code requests}, then steady. */
    record Limit(int requests, Duration window) {
        public Limit {
            if (requests < 1) {
                throw new IllegalArgumentException("A limit allows at least one request");
            }
            Objects.requireNonNull(window, "window");
            if (window.isZero() || window.isNegative()) {
                throw new IllegalArgumentException("A limit's window must be positive");
            }
        }
    }

    /** {@code allowed}, or how long until the next request would be. */
    record Decision(boolean allowed, Duration retryAfter) {
        public static final Decision ALLOW = new Decision(true, Duration.ZERO);
    }

    /** Takes one request from {@code key}'s allowance under {@code limit}. */
    Decision take(String key, Limit limit);
}
