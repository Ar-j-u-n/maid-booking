package com.example.maidbooking.api;

import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Live updates for the signed-in app, as server-sent events: one long GET the server writes to whenever a booking of
 * the caller's changes. A customer hears about their bookings; a professional about their jobs, including one just
 * handed to them or taken away. Each event is {@code event: booking} with {@code data: {"id": "..."}}; the app then
 * reads the booking through the normal API. {@code event: ready} opens the stream (reload everything once, in case
 * something changed while disconnected), and a comment every {@code events.heartbeat-seconds} keeps proxies from
 * closing a quiet connection.
 *
 * <p>The stream ends after {@code events.max-minutes}; the app reconnects (with a fresh token check) and gets
 * {@code ready} again; it ends at once when the session does (sign-out, suspension, deletion). Server-sent events rather than a WebSocket: updates only flow one way, and a plain HTTP request
 * keeps the same bearer token, the same access rules and the same proxies as the rest of the API.
 */
@RestController
@RequestMapping("/api/v1")
@Access(Access.Level.SIGNED_IN)
public class EventsController {

    private final LiveUpdates live;
    private final Duration maxAge;
    private final Set<SseEmitter> open = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "events-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    public EventsController(LiveUpdates live,
                            @Value("${events.heartbeat-seconds:20}") long heartbeatSeconds,
                            @Value("${events.max-minutes:30}") long maxMinutes) {
        this.live = live;
        this.maxAge = Duration.ofMinutes(maxMinutes);
        heartbeat.scheduleWithFixedDelay(this::beat, heartbeatSeconds, heartbeatSeconds, TimeUnit.SECONDS);
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me)
            throws IOException {
        if (me == null) {
            throw new UnauthorizedException("Sign in to get live updates", "SIGN_IN_REQUIRED");
        }
        List<String> audiences = new ArrayList<>(List.of(LiveUpdates.account(me.accountId())));
        if (me.maidId() != null) {
            audiences.add(LiveUpdates.maid(me.maidId()));
        }
        SseEmitter emitter = new SseEmitter(maxAge.toMillis());
        // Signing out (or the account suspended or deleted) ends the stream at once.
        LiveUpdates.Subscription subscription = live.subscribe(me.sessionId(), audiences, event -> {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().name(event.type()).data(Map.of("id", event.id())));
            }
        }, emitter::complete);
        Runnable closed = () -> {
            subscription.close();
            open.remove(emitter);
        };
        emitter.onCompletion(closed);
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> closed.run());
        open.add(emitter);
        synchronized (emitter) {
            emitter.send(SseEmitter.event().name("ready").data(Map.of()));
        }
        return emitter;
    }

    private void beat() {
        for (SseEmitter emitter : Set.copyOf(open)) {
            try {
                synchronized (emitter) {
                    emitter.send(SseEmitter.event().comment("still here"));
                }
            } catch (IOException | IllegalStateException gone) {
                open.remove(emitter);
                emitter.completeWithError(gone);
            }
        }
    }

    @PreDestroy
    void stop() {
        heartbeat.shutdownNow();
        Set.copyOf(open).forEach(SseEmitter::complete);
    }
}
