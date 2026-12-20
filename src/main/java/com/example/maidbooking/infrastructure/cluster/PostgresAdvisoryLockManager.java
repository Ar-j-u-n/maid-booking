package com.example.maidbooking.infrastructure.cluster;

import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.infrastructure.lock.PerMaidLockManager;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.function.Supplier;
import javax.sql.DataSource;

/**
 * Locks that hold across every server sharing one PostgreSQL database: a session-level advisory lock
 * ({@code pg_advisory_lock}) per key, on top of the in-process lock ({@link PerMaidLockManager}).
 *
 * <ul>
 *   <li>The in-process lock is taken first, so threads of one server queue in memory and don't each hold a database
 *       connection while they wait.</li>
 *   <li>A thread holds one connection from {@code lockPool} for all the locks it has at once (nested locks reuse it;
 *       PostgreSQL counts a session's advisory locks, so a nested lock on the same key is fine), and gives it back
 *       when its last lock is released. {@code lockPool} must be separate from the pool the repositories use: a
 *       thread holding a lock still needs a connection for its queries.</li>
 *   <li>A key is hashed to 64 bits; two keys sharing a hash only wait for each other, never break.</li>
 *   <li>If the connection drops, PostgreSQL releases its locks; the work in progress still finishes, so a crash of the
 *       database mid-way is no worse than today's single server crashing.</li>
 * </ul>
 */
public final class PostgresAdvisoryLockManager implements MaidLockManager {

    private final DataSource lockPool;
    private final MaidLockManager local = new PerMaidLockManager();
    private final ThreadLocal<Held> held = new ThreadLocal<>();

    private static final class Held {
        final Connection connection;
        int count;

        Held(Connection connection) {
            this.connection = connection;
        }
    }

    public PostgresAdvisoryLockManager(DataSource lockPool) {
        this.lockPool = lockPool;
    }

    @Override
    public <T> T withLock(String key, Supplier<T> action) {
        return local.withLock(key, () -> {
            long id = hash(key);
            Held current = acquire();
            try {
                run(current.connection, "select pg_advisory_lock(?)", id);
                try {
                    return action.get();
                } finally {
                    unlock(current, id);
                }
            } finally {
                release(current);
            }
        });
    }

    /** The 64-bit lock id of {@code key}. */
    static long hash(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(("lock:" + key).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest, 0, Long.BYTES).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private Held acquire() {
        Held current = held.get();
        if (current == null) {
            try {
                current = new Held(lockPool.getConnection());
            } catch (SQLException e) {
                throw new IllegalStateException("No database connection for a lock", e);
            }
            held.set(current);
        }
        current.count++;
        return current;
    }

    private void release(Held current) {
        if (--current.count == 0) {
            held.remove();
            try {
                current.connection.close();
            } catch (SQLException ignored) {
                // Closing returns it to the pool; a broken one is dropped there.
            }
        }
    }

    private static void unlock(Held current, long id) {
        try {
            run(current.connection, "select pg_advisory_unlock(?)", id);
        } catch (IllegalStateException e) {
            // The connection is gone, and its locks with it.
        }
    }

    private static void run(Connection connection, String sql, long id) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            statement.execute();
        } catch (SQLException e) {
            throw new IllegalStateException("Lock call failed: " + sql, e);
        }
    }
}
