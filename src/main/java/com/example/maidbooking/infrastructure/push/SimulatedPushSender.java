package com.example.maidbooking.infrastructure.push;

import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.push.Device;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends nothing: writes each push to the log (the token shortened) and keeps the latest, so the whole path can be
 * seen working without a Firebase project or an Apple key. Used for a platform until its real sender is configured.
 */
public final class SimulatedPushSender implements PushSender {

    /** One push as it would have gone out. */
    public record Sent(Device device, Message message) {
    }

    private static final Logger log = LoggerFactory.getLogger(SimulatedPushSender.class);
    private static final int KEEP = 200;

    private final Deque<Sent> sent = new ArrayDeque<>();

    @Override
    public Result send(Device device, Message message) {
        log.info("Push (simulated) to {} {} for account {}: {} {}", device.platform(), device.shortToken(),
                device.accountId(), message.type(), message.id());
        synchronized (sent) {
            sent.addLast(new Sent(device, message));
            while (sent.size() > KEEP) {
                sent.removeFirst();
            }
        }
        return Result.SENT;
    }

    /** The latest pushes, oldest first. */
    public List<Sent> sent() {
        synchronized (sent) {
            return List.copyOf(sent);
        }
    }
}
