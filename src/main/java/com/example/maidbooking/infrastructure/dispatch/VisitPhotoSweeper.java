package com.example.maidbooking.infrastructure.dispatch;

import com.example.maidbooking.application.VisitPhotoService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Every {@code periodMinutes}: deletes visit photos older than {@code visit-photos.keep-days}. One thread; a failed
 * round is logged and the next one runs. Every server may run it: deleting what is already gone changes nothing.
 */
public final class VisitPhotoSweeper implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(VisitPhotoSweeper.class);

    private final VisitPhotoService photos;
    private final long periodMinutes;
    private ScheduledExecutorService timer;

    public VisitPhotoSweeper(VisitPhotoService photos, long periodMinutes) {
        this.photos = photos;
        this.periodMinutes = periodMinutes;
    }

    /** One round, on demand. */
    public void sweep() {
        try {
            int deleted = photos.sweep();
            if (deleted > 0) {
                log.info("Deleted {} visit photo(s) past their keeping time", deleted);
            }
        } catch (RuntimeException e) {
            log.warn("Deleting old visit photos failed; trying again next round", e);
        }
    }

    @Override
    public synchronized void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "visit-photo-sweep");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(this::sweep, 1, periodMinutes, TimeUnit.MINUTES);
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
