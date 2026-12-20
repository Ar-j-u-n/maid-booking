package com.example.maidbooking.infrastructure.lock;

import com.example.maidbooking.application.port.MaidLockManager;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One fair ReentrantLock per maid, created on first use. Only works inside one JVM; with several
 * instances this becomes a database row lock or a distributed lock (see README).
 * Locks are never removed; there is one per maid, so memory grows with the number of maids only.
 */
public final class PerMaidLockManager implements MaidLockManager {

    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @Override
    public <T> T withLock(String maidId, Supplier<T> action) {
        ReentrantLock lock = locks.computeIfAbsent(maidId, id -> new ReentrantLock(true));
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}
