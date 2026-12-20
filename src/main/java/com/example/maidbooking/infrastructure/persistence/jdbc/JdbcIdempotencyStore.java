package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.fasterxml.jackson.databind.JavaType;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Idempotency keys in a table, so a replayed request gets the same answer after a restart. {@code scope}
 * separates the kinds of request (bookings, payments, cancellations) that keep their own keys.
 */
public final class JdbcIdempotencyStore<T> implements IdempotencyStore<T> {

    private final JdbcTemplate jdbc;
    private final StorageJson json;
    private final String scope;
    private final JavaType resultType;

    public JdbcIdempotencyStore(JdbcTemplate jdbc, StorageJson json, String scope, Class<T> resultType) {
        this.jdbc = jdbc;
        this.json = json;
        this.scope = scope;
        this.resultType = json.type(resultType);
    }

    @Override
    public Optional<Entry<T>> claim(IdempotencyKey key, String fingerprint) {
        int inserted = jdbc.update("""
                insert into idempotency_keys (scope, key, fingerprint) values (?, ?, ?)
                on conflict (scope, key) do nothing
                """, scope, key.value(), fingerprint);
        if (inserted == 1) {
            return Optional.empty();
        }
        return jdbc.query("select fingerprint, result from idempotency_keys where scope = ? and key = ?",
                (rs, n) -> {
                    String result = rs.getString(2);
                    T value = result == null ? null : json.<T>read(result, resultType);
                    return new Entry<>(rs.getString(1), value);
                }, scope, key.value()).stream().findFirst();
    }

    @Override
    public void complete(IdempotencyKey key, T result) {
        jdbc.update("update idempotency_keys set result = ?::jsonb where scope = ? and key = ?",
                json.write(result), scope, key.value());
    }

    @Override
    public void release(IdempotencyKey key) {
        jdbc.update("delete from idempotency_keys where scope = ? and key = ? and result is null", scope, key.value());
    }
}
