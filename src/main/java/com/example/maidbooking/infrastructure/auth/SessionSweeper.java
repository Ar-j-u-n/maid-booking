package com.example.maidbooking.infrastructure.auth;

import com.example.maidbooking.application.AuthService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Every {@code periodMinutes}: forgets sessions that were revoked or have expired. Their tokens are refused anyway;
 * this keeps the table to the sessions that can still be used. Safe on any number of servers at once (a plain
 * delete). One thread; a failed round is logged and the next one runs.
 */
public final class SessionSweeper implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SessionSweeper.class);

    private final AuthService auth;
    private final long periodMinutes;
    private ScheduledExecutorService timer;

    public SessionSweeper(AuthService auth, long periodMinutes) {
        this.auth = auth;
        this.periodMinutes = periodMinutes;
    }

    /** One round, on demand. */
    public void sweep() {
        try {
            int forgotten = auth.forgetEndedSessions();
            if (forgotten > 0) {
                log.debug("Forgot {} ended session(s)", forgotten);
            }
        } catch (RuntimeException e) {
            log.warn("Forgetting ended sessions failed; trying again next round", e);
        }
    }

    @Override
    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "session-sweep");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(this::sweep, periodMinutes, periodMinutes, TimeUnit.MINUTES);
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
