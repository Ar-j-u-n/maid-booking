package com.example.maidbooking.infrastructure.dispatch;

import com.example.maidbooking.application.VisitTracking;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Every {@code periodSeconds}: forgets professionals' points that went stale (their app stopped sending) or whose
 * visit moved on without an event reaching this server. One thread; a failed round is logged and the next one runs.
 */
public final class TrackingSweeper implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TrackingSweeper.class);

    private final VisitTracking tracking;
    private final long periodSeconds;
    private ScheduledExecutorService timer;

    public TrackingSweeper(VisitTracking tracking, long periodSeconds) {
        this.tracking = tracking;
        this.periodSeconds = periodSeconds;
    }

    /** One round, on demand. */
    public void sweep() {
        try {
            int forgotten = tracking.sweep();
            if (forgotten > 0) {
                log.debug("Forgot {} professional location(s)", forgotten);
            }
        } catch (RuntimeException e) {
            log.warn("Forgetting stale locations failed; trying again next round", e);
        }
    }

    @Override
    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "tracking-sweep");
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
