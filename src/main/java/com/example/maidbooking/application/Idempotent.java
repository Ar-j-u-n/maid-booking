package com.example.maidbooking.application;

import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.domain.payment.IdempotencyConflictException;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Runs a request at most once per Idempotency-Key.
 * <ul>
 *   <li>New key: run it; on success remember the result, on failure free the key so a retry runs again.</li>
 *   <li>Same key, same request: return the remembered result without running anything.</li>
 *   <li>Same key, different request, or the first one still running: 409.</li>
 * </ul>
 *
 * @param value    what the request produced (now or the first time)
 * @param replayed true when {@code value} was remembered rather than produced by this call
 */
public record Idempotent<T>(T value, boolean replayed) {

    /**
     * @param what        names the request in error messages, e.g. "payment"
     * @param fingerprint identifies "the same request"
     */
    public static <T> Idempotent<T> run(IdempotencyStore<T> store, IdempotencyKey key, String fingerprint,
                                        String what, Supplier<T> request) {
        Optional<IdempotencyStore.Entry<T>> previous = store.claim(key, fingerprint);
        if (previous.isPresent()) {
            IdempotencyStore.Entry<T> entry = previous.get();
            if (!entry.fingerprint().equals(fingerprint)) {
                throw IdempotencyConflictException.differentRequest(
                        "Idempotency-Key '" + key.value() + "' was already used for a different " + what + " request");
            }
            if (entry.inProgress()) {
                throw IdempotencyConflictException.inProgress(
                        "A " + what + " with Idempotency-Key '" + key.value() + "' is still being processed");
            }
            return new Idempotent<>(entry.result(), true);
        }
        try {
            T result = request.get();
            store.complete(key, result);
            return new Idempotent<>(result, false);
        } catch (RuntimeException e) {
            store.release(key);
            throw e;
        }
    }
}
