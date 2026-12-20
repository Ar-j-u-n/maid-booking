package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.util.Optional;

/**
 * Remembers what each Idempotency-Key produced: a payment id, a booking id or a cancellation result.
 * Use one store per kind of request, so a key reused across kinds never collides.
 *
 * @param <T> what a completed request leaves behind
 */
public interface IdempotencyStore<T> {

    /**
     * Atomically claims the key for a request with this fingerprint.
     *
     * @return empty if this call claimed the key; otherwise the entry that already holds it
     */
    Optional<Entry<T>> claim(IdempotencyKey key, String fingerprint);

    /** Binds a claimed key to what its request produced. */
    void complete(IdempotencyKey key, T result);

    /** Frees a claimed key when the request failed before producing anything. */
    void release(IdempotencyKey key);

    record Entry<T>(String fingerprint, T result) {
        public boolean inProgress() {
            return result == null;
        }
    }
}
