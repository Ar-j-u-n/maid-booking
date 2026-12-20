package com.example.maidbooking.application;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Forgets a professional's point the moment their visit moves on: every booking event (arrived, started, finished,
 * cancelled, handed to someone else) runs {@link VisitTracking#tidy} for that booking, off the publisher's thread.
 * The read side never shows a point that's no longer on the way anyway; this keeps none stored longer than needed.
 */
public final class LocationTidier implements LiveUpdates.Sink, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LocationTidier.class);

    private final VisitTracking tracking;
    private final ExecutorService tidying = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "location-tidier");
        thread.setDaemon(true);
        return thread;
    });

    public LocationTidier(VisitTracking tracking) {
        this.tracking = tracking;
    }

    @Override
    public void published(String audience, LiveUpdates.Event event) {
        if (!"booking".equals(event.type())) {
            return;
        }
        tidying.execute(() -> {
            try {
                tracking.tidy(event.id());
            } catch (RuntimeException e) {
                log.warn("Forgetting locations of booking {} failed; the sweep will", event.id(), e);
            }
        });
    }

    @Override
    public void close() {
        tidying.shutdown();
    }
}
