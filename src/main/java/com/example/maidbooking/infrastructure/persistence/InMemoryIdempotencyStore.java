package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** putIfAbsent makes the claim atomic: of two concurrent requests with one key, exactly one wins. */
public final class InMemoryIdempotencyStore<T> implements IdempotencyStore<T> {

    private final Map<String, Entry<T>> entries = new ConcurrentHashMap<>();

    @Override
    public Optional<Entry<T>> claim(IdempotencyKey key, String fingerprint) {
        return Optional.ofNullable(entries.putIfAbsent(key.value(), new Entry<>(fingerprint, null)));
    }

    @Override
    public void complete(IdempotencyKey key, T result) {
        entries.computeIfPresent(key.value(), (k, entry) -> new Entry<>(entry.fingerprint(), result));
    }

    @Override
    public void release(IdempotencyKey key) {
        entries.computeIfPresent(key.value(), (k, entry) -> entry.inProgress() ? null : entry);
    }
}
