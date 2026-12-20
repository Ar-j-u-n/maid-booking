package com.example.maidbooking.application;

import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;

/**
 * The signed-in app registers its push token, and can take it off again. A token belongs to the session that
 * registered it last: a phone signed in by someone else moves to them, so it never gets the previous user's pushes.
 */
public final class DeviceService {

    private final DeviceRepository devices;
    private final Clock clock;

    public DeviceService(DeviceRepository devices, Clock clock) {
        this.devices = devices;
        this.clock = clock;
    }

    public Device register(Principal me, String token, DevicePlatform platform) {
        Principal caller = require(me);
        if (!Device.isToken(token)) {
            throw ValidationException.field("token", "Send the push token the phone gave you");
        }
        if (platform == null) {
            throw ValidationException.field("platform", "Say whether this is ANDROID or IOS");
        }
        return devices.save(new Device(token, platform, caller.accountId(), caller.sessionId(), clock.instant()));
    }

    /** Stops pushes to this device; a token that isn't the caller's is left alone (and not revealed). */
    public void unregister(Principal me, String token) {
        Principal caller = require(me);
        devices.findByToken(token == null ? "" : token)
                .filter(device -> device.accountId().equals(caller.accountId()))
                .ifPresent(device -> devices.delete(device.token()));
    }

    private static Principal require(Principal me) {
        if (me == null || me.sessionId() == null) {
            throw new UnauthorizedException("Sign in to get notifications", "SIGN_IN_REQUIRED");
        }
        return me;
    }
}
