package com.example.maidbooking.infrastructure.push;

import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import java.util.EnumMap;
import java.util.Map;

/** Sends each push through its platform's sender: FCM for Android, APNs for iOS, or the simulated one. */
public final class PlatformPushSender implements PushSender {

    private final Map<DevicePlatform, PushSender> byPlatform;

    public PlatformPushSender(Map<DevicePlatform, PushSender> byPlatform) {
        this.byPlatform = new EnumMap<>(byPlatform);
        for (DevicePlatform platform : DevicePlatform.values()) {
            if (!this.byPlatform.containsKey(platform)) {
                throw new IllegalArgumentException("No push sender for " + platform);
            }
        }
    }

    @Override
    public Result send(Device device, Message message) {
        return byPlatform.get(device.platform()).send(device, message);
    }
}
