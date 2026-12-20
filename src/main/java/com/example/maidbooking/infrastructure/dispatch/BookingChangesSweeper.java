package com.example.maidbooking.infrastructure.dispatch;

import com.example.maidbooking.application.BookingChanges;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Every {@code periodSeconds}: refunds requests for more time nobody answered in time, and refunds visits we couldn't
 * serve whose customer didn't choose in time. One thread; a failed round is logged and the next one runs anyway.
 */
public final class BookingChangesSweeper implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(BookingChangesSweeper.class);

    private final BookingChanges changes;
    private final long periodSeconds;
    private ScheduledExecutorService timer;

    public BookingChangesSweeper(BookingChanges changes, long periodSeconds) {
        this.changes = changes;
        this.periodSeconds = periodSeconds;
    }

    /** One round, on demand. */
    public void sweep() {
        try {
            int lapsed = changes.extensions().lapseStale().size();
            int refunded = changes.recoveries().settleOverdue().size();
            if (lapsed + refunded > 0) {
                log.info("Refunded {} unanswered request(s) for more time and {} unchosen recovery(ies)", lapsed,
                        refunded);
            }
        } catch (RuntimeException e) {
            log.warn("Settling booking changes failed; trying again next round", e);
        }
    }

    @Override
    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "booking-changes");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(this::sweep, periodSeconds, periodSeconds, TimeUnit.SECONDS);
    }

    @Override
    public synchronized void stop() {
        if (timer != null) {
            timer.shutdownNow();
            timer = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return timer != null;
    }
}
