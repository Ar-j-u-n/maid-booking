package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.push.Device;
import java.util.Objects;

/**
 * Sends a push notification to one device. The message carries ids only, never names, addresses or amounts: the app
 * reads what changed through the API, which checks who may see it (the same rule as live updates).
 */
public interface PushSender {

    /** What changed: {@code type} of record ("booking") and its {@code id}. */
    record Message(String type, String id) {
        public Message {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(id, "id");
        }
    }

    enum Result {
        SENT,
        /** The token is no longer valid (app uninstalled, token rotated): forget the device. */
        GONE,
        /** Not sent this time (network, the service unavailable); the device is kept. */
        FAILED
    }

    Result send(Device device, Message message);
}
