package com.example.maidbooking.application.port;

import java.util.function.Supplier;

/**
 * Serializes check-then-write work per maid, so two requests can never both see a slot as free and both
 * take it. Work for different maids runs in parallel.
 */
public interface MaidLockManager {

    <T> T withLock(String maidId, Supplier<T> action);
}
