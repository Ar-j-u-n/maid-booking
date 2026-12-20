package com.example.maidbooking.infrastructure.dispatch;

import com.example.maidbooking.application.Dispatcher;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Every {@code periodSeconds}, hands on the paid bookings whose professional hasn't answered in time
 * ({@link Dispatcher#handOnUnanswered()}). One thread; a failed round is logged and the next one runs anyway.
 * Stops with the application.
 */
public final class UnansweredJobSweeper implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(UnansweredJobSweeper.class);

    private final Dispatcher dispatcher;
    private final long periodSeconds;
    private ScheduledExecutorService timer;

    public UnansweredJobSweeper(Dispatcher dispatcher, long periodSeconds) {
        this.dispatcher = dispatcher;
        this.periodSeconds = periodSeconds;
    }

    /** One round, on demand. */
    public void sweep() {
        try {
            var handed = dispatcher.handOnUnanswered().stream().filter(h -> h.handedOn() || h.withdrawn()).count();
            if (handed > 0) {
                log.info("Handed on {} unanswered booking(s)", handed);
            }
        } catch (RuntimeException e) {
            log.warn("Handing on unanswered bookings failed; trying again next round", e);
        }
    }

    @Override
    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "unanswered-jobs");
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
