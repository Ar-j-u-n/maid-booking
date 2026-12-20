package com.example.maidbooking.domain.push;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A device that gets push notifications: its push {@code token} (from FCM or APNs), and the signed-in session that
 * registered it. Pushes go to it only while that session is open, so signing out (or the account being suspended or
 * deleted) stops them without the app having to say so.
 */
public record Device(String token, DevicePlatform platform, String accountId, String sessionId, Instant registeredAt) {

    /** FCM tokens are about 160 characters and APNs tokens 64 hex digits; anything printable, within reason. */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9:_\\-.]{8,4096}");

    public Device {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(registeredAt, "registeredAt");
    }

    public static boolean isToken(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    /** The token's end, for logs: a whole token is a credential to message the device. */
    public String shortToken() {
        return "…" + token.substring(Math.max(0, token.length() - 6));
    }
}
