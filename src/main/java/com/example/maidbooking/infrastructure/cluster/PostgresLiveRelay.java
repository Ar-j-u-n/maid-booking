package com.example.maidbooking.infrastructure.cluster;

import com.example.maidbooking.application.LiveUpdates;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Live updates between servers through PostgreSQL: {@code NOTIFY live_updates} sends a signal, and every server
 * (this one included) {@code LISTEN}s on its own connection and hands what it hears to its subscribers.
 *
 * <p>A notification carries ids only ({@code {"k":"d","a":"account:…","t":"booking","i":"…"}} or
 * {@code {"k":"s","s":"<session id>"}}); PostgreSQL delivers it after the sending statement commits, to every
 * listening connection. If the listening connection drops, the relay reconnects with a growing pause; signals sent
 * meanwhile are missed, and apps catch up when their own stream reconnects (it starts with {@code ready}).
 */
public final class PostgresLiveRelay implements LiveUpdates.Relay {

    static final String CHANNEL = "live_updates";
    private static final Logger log = LoggerFactory.getLogger(PostgresLiveRelay.class);

    private final JdbcTemplate jdbc;
    private final Supplier<Connection> listenConnection;
    private final ObjectMapper json = new ObjectMapper();
    private volatile boolean running;
    private Thread listener;

    /**
     * @param jdbc             sends notifications (any pooled connection)
     * @param listenConnection opens the connection that listens: a dedicated one, held for as long as it works
     */
    public PostgresLiveRelay(JdbcTemplate jdbc, Supplier<Connection> listenConnection) {
        this.jdbc = jdbc;
        this.listenConnection = listenConnection;
    }

    @Override
    public synchronized void start(Consumer<LiveUpdates.Signal> receiver) {
        if (running) {
            return;
        }
        running = true;
        listener = new Thread(() -> listen(receiver), "live-updates-listen");
        listener.setDaemon(true);
        listener.start();
    }

    @Override
    public void broadcast(LiveUpdates.Signal signal) {
        jdbc.queryForObject("select pg_notify(?, ?)::text", String.class, CHANNEL, encode(signal));
    }

    @Override
    public synchronized void close() {
        running = false;
        if (listener != null) {
            listener.interrupt();
        }
    }

    String encode(LiveUpdates.Signal signal) {
        ObjectNode node = json.createObjectNode();
        if (signal instanceof LiveUpdates.Signal.Delivery delivery) {
            node.put("k", "d").put("a", delivery.audience()).put("t", delivery.event().type())
                    .put("i", delivery.event().id());
        } else if (signal instanceof LiveUpdates.Signal.SessionEnded ended) {
            node.put("k", "s").put("s", ended.sessionId());
        }
        return node.toString();
    }

    LiveUpdates.Signal decode(String payload) {
        try {
            JsonNode node = json.readTree(payload);
            return switch (node.path("k").asText()) {
                case "d" -> new LiveUpdates.Signal.Delivery(node.path("a").asText(),
                        new LiveUpdates.Event(node.path("t").asText(), node.path("i").asText()));
                case "s" -> new LiveUpdates.Signal.SessionEnded(node.path("s").asText());
                default -> null;
            };
        } catch (Exception e) {
            return null;
        }
    }

    private void listen(Consumer<LiveUpdates.Signal> receiver) {
        Duration pause = Duration.ofSeconds(1);
        while (running) {
            try (Connection connection = listenConnection.get()) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN " + CHANNEL);
                }
                pause = Duration.ofSeconds(1);
                PGConnection pg = connection.unwrap(PGConnection.class);
                while (running) {
                    PGNotification[] notifications = pg.getNotifications(5_000);
                    if (notifications == null) {
                        continue;
                    }
                    for (PGNotification notification : notifications) {
                        LiveUpdates.Signal signal = decode(notification.getParameter());
                        if (signal != null) {
                            try {
                                receiver.accept(signal);
                            } catch (RuntimeException e) {
                                log.warn("A live update could not be delivered", e);
                            }
                        }
                    }
                }
            } catch (SQLException | RuntimeException e) {
                if (!running) {
                    return;
                }
                log.warn("Live updates lost their database connection; retrying in {}", pause, e);
                try {
                    Thread.sleep(pause.toMillis());
                } catch (InterruptedException interrupted) {
                    return;
                }
                pause = pause.multipliedBy(2).compareTo(Duration.ofSeconds(30)) > 0
                        ? Duration.ofSeconds(30) : pause.multipliedBy(2);
            }
        }
    }
}
