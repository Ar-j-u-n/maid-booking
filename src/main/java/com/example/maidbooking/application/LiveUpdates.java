package com.example.maidbooking.application;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Tells signed-in apps, at once, that something of theirs changed, so they reload it instead of polling: a customer
 * sees "Confirmed" the moment their professional accepts, a professional sees a job the moment it is handed to them.
 *
 * <p>An event says only what changed ({@code booking} and its id), never the data: the app reads that through the
 * normal API, which checks who may see what. So a missed, repeated or late event can never show stale or someone
 * else's data; at worst the app reloads once too often. Events for the same audience and record that arrive within
 * {@link #COALESCE_MILLIS} are sent once, after the change that caused them (a payment and its refund, say) is done.
 *
 * <p>Subscribers live in the process their app is connected to. A {@link Relay} carries every delivery (and every
 * session that ended) to all running servers, this one included: in one process that is a direct call
 * ({@link #localRelay()}), with several servers on PostgreSQL it is LISTEN/NOTIFY. {@link Sink}s, such as push
 * notifications, hear each event once, on the server that published it.
 *
 * <p>A subscription opened for a session ({@link #subscribe(String, Collection, Subscriber, Runnable)}) ends when
 * that session does ({@link #endSession}): signing out, or an account suspended or deleted, closes its streams at
 * once rather than when they next time out.
 */
public final class LiveUpdates implements AutoCloseable {

    /** Something changed: {@code type} is what kind of record ("booking"), {@code id} which one. */
    public record Event(String type, String id) {
        public Event {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(id, "id");
        }
    }

    /** One open connection. Throwing from {@link #send} drops the subscriber (the app has gone). */
    public interface Subscriber {
        void send(Event event) throws Exception;
    }

    /** Stops a subscription; safe to call more than once. */
    public interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    /** Hears each published event once, on the server that published it (after coalescing). Must not block. */
    public interface Sink {
        void published(String audience, Event event);
    }

    /** What a {@link Relay} carries between servers: ids only. */
    public sealed interface Signal {
        /** Deliver {@code event} to the subscribers of {@code audience}. */
        record Delivery(String audience, Event event) implements Signal {
            public Delivery {
                Objects.requireNonNull(audience, "audience");
                Objects.requireNonNull(event, "event");
            }
        }

        /** The session ended: close its streams. */
        record SessionEnded(String sessionId) implements Signal {
            public SessionEnded {
                Objects.requireNonNull(sessionId, "sessionId");
            }
        }
    }

    /**
     * Carries signals to every running server, this one included, each of which hands them to the receiver given to
     * {@link #start}. Delivery is best effort: an app that missed one reloads when it reconnects.
     */
    public interface Relay extends AutoCloseable {
        void start(Consumer<Signal> receiver);

        void broadcast(Signal signal);

        @Override
        default void close() {
        }
    }

    /** One server: signals go straight to this process's subscribers. */
    public static Relay localRelay() {
        return new Relay() {
            private volatile Consumer<Signal> receiver = signal -> { };

            @Override
            public void start(Consumer<Signal> receiver) {
                this.receiver = receiver;
            }

            @Override
            public void broadcast(Signal signal) {
                receiver.accept(signal);
            }
        };
    }

    static final long COALESCE_MILLIS = 250;

    private final Relay relay;
    private final List<Sink> sinks = new CopyOnWriteArrayList<>();
    private final Map<String, Set<Subscriber>> byAudience = new ConcurrentHashMap<>();
    private final Map<String, Set<Runnable>> bySession = new ConcurrentHashMap<>();
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService delivery = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "live-updates");
        thread.setDaemon(true);
        return thread;
    });

    /** In one process only. */
    public LiveUpdates() {
        this(localRelay());
    }

    /** Across servers through {@code relay}. */
    public LiveUpdates(Relay relay) {
        this.relay = Objects.requireNonNull(relay, "relay");
        relay.start(this::receive);
    }

    /** {@code sink} hears every event published from now on. */
    public void addSink(Sink sink) {
        sinks.add(Objects.requireNonNull(sink, "sink"));
    }

    /** The audience of a signed-in account: customers, and the account side of a professional. */
    public static String account(String accountId) {
        return "account:" + accountId;
    }

    /** The audience of a professional's record: their jobs. */
    public static String maid(String maidId) {
        return "maid:" + maidId;
    }

    /** {@code subscriber} hears every event for any of {@code audiences} until the subscription is closed. */
    public Subscription subscribe(Collection<String> audiences, Subscriber subscriber) {
        Set<String> joined = new LinkedHashSet<>(audiences);
        joined.forEach(a -> byAudience.computeIfAbsent(a, k -> ConcurrentHashMap.newKeySet()).add(subscriber));
        return () -> joined.forEach(a -> byAudience.computeIfPresent(a, (k, set) -> {
            set.remove(subscriber);
            return set.isEmpty() ? null : set;
        }));
    }

    /**
     * As {@link #subscribe(Collection, Subscriber)}, for the signed-in session {@code sessionId}: when that session
     * ends, the subscription is closed and {@code onSessionEnd} runs (to close the connection).
     */
    public Subscription subscribe(String sessionId, Collection<String> audiences, Subscriber subscriber,
                                  Runnable onSessionEnd) {
        Objects.requireNonNull(sessionId, "sessionId");
        Subscription events = subscribe(audiences, subscriber);
        Runnable[] ending = new Runnable[1];
        Subscription whole = () -> {
            events.close();
            bySession.computeIfPresent(sessionId, (k, set) -> {
                set.remove(ending[0]);
                return set.isEmpty() ? null : set;
            });
        };
        ending[0] = () -> {
            whole.close();
            onSessionEnd.run();
        };
        bySession.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet()).add(ending[0]);
        return whole;
    }

    /** The session ended (signed out, suspended, deleted): close its streams on every server. */
    public void endSession(String sessionId) {
        relay.broadcast(new Signal.SessionEnded(sessionId));
    }

    /** Sends {@code event} to everyone in {@code audiences}, shortly and once. Never blocks the caller. */
    public void publish(Collection<String> audiences, Event event) {
        for (String audience : new LinkedHashSet<>(audiences)) {
            String key = audience + "|" + event.type() + "|" + event.id();
            if (pending.add(key)) {
                delivery.schedule(() -> {
                    pending.remove(key);
                    send(audience, event);
                }, COALESCE_MILLIS, TimeUnit.MILLISECONDS);
            }
        }
    }

    /** How many connections are open now (for the health of the feature, and tests). */
    public int subscribers() {
        return byAudience.values().stream().mapToInt(Set::size).sum();
    }

    /** Stops delivering; Spring calls it when the application stops. */
    @Override
    public void close() {
        delivery.shutdownNow();
        try {
            relay.close();
        } catch (Exception ignored) {
            // Stopping anyway.
        }
    }

    private void send(String audience, Event event) {
        try {
            relay.broadcast(new Signal.Delivery(audience, event));
        } catch (RuntimeException unreachable) {
            // Best effort: the app reloads when it reconnects.
        }
        for (Sink sink : sinks) {
            try {
                sink.published(audience, event);
            } catch (RuntimeException ignored) {
                // A sink failing never stops live updates.
            }
        }
    }

    /** A signal from any server, this one included. */
    private void receive(Signal signal) {
        if (signal instanceof Signal.Delivery delivery) {
            deliver(delivery.audience(), delivery.event());
        } else if (signal instanceof Signal.SessionEnded ended) {
            Set<Runnable> endings = bySession.get(ended.sessionId());
            if (endings != null) {
                Set.copyOf(endings).forEach(Runnable::run);
            }
        }
    }

    private void deliver(String audience, Event event) {
        Set<Subscriber> listening = byAudience.get(audience);
        if (listening == null) {
            return;
        }
        for (Subscriber subscriber : Set.copyOf(listening)) {
            try {
                subscriber.send(event);
            } catch (Exception gone) {
                listening.remove(subscriber);
            }
        }
    }
}
