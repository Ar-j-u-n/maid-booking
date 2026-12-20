package com.example.maidbooking.infrastructure.ratelimit;

import com.example.maidbooking.application.port.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Token buckets in memory, one per key: a bucket holds up to {@code requests} tokens and refills continuously over
 * {@code window}; each request takes one. Per server only (see {@link RateLimiter}).
 *
 * <p>Memory is bounded: every {@link #SWEEP_EVERY} requests, buckets that have refilled completely (idle clients)
 * are dropped, as a full bucket is the same as none. If more than {@code maxKeys} are still in use after that, all
 * are dropped: for a moment everyone gets a fresh allowance, rather than the server running out of memory.
 */
public final class InMemoryRateLimiter implements RateLimiter {

    static final int SWEEP_EVERY = 4096;

    private final Clock clock;
    private final int maxKeys;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong taken = new AtomicLong();

    private static final class Bucket {
        final Limit limit;
        double tokens;
        long updatedNanos;

        Bucket(Limit limit, long now) {
            this.limit = limit;
            this.tokens = limit.requests();
            this.updatedNanos = now;
        }

        /** Tokens refill at requests per window. */
        void refill(long now) {
            double perNano = limit.requests() / (double) limit.window().toNanos();
            tokens = Math.min(limit.requests(), tokens + (now - updatedNanos) * perNano);
            updatedNanos = now;
        }

        Duration untilNext() {
            double perNano = limit.requests() / (double) limit.window().toNanos();
            return Duration.ofNanos((long) Math.ceil((1 - tokens) / perNano));
        }
    }

    public InMemoryRateLimiter(Clock clock, int maxKeys) {
        this.clock = clock;
        this.maxKeys = maxKeys;
    }

    @Override
    public Decision take(String key, Limit limit) {
        long now = nanos();
        if (taken.incrementAndGet() % SWEEP_EVERY == 0) {
            sweep(now);
        }
        Bucket bucket = buckets.compute(key, (k, existing) ->
                existing == null || !existing.limit.equals(limit) ? new Bucket(limit, now) : existing);
        synchronized (bucket) {
            bucket.refill(now);
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return Decision.ALLOW;
            }
            return new Decision(false, bucket.untilNext());
        }
    }

    /** How many keys are tracked (for tests). */
    int size() {
        return buckets.size();
    }

    void sweep(long now) {
        buckets.values().removeIf(bucket -> {
            synchronized (bucket) {
                bucket.refill(now);
                return bucket.tokens >= bucket.limit.requests();
            }
        });
        if (buckets.size() > maxKeys) {
            buckets.clear();
        }
    }

    private long nanos() {
        java.time.Instant now = clock.instant();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }
}
