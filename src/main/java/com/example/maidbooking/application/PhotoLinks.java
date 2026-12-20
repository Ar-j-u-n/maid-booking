package com.example.maidbooking.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Short-lived links to visit photos, so an app's image loader can fetch one without a sign-in header. A link names the
 * photo, when it stops working and an HMAC-SHA256 of both; anyone holding it can open that one photo until then, and
 * nothing else. Links are given only to the people who may see the photo (the booking's customer, its professional,
 * admins), inside answers they already had to sign in for.
 *
 * <p>Expiry snaps to whole windows of {@code lifetime}: every link made within one window is the same (so the apps'
 * image caches keep working) and lasts from {@code lifetime} to twice that. The key is derived from the session
 * token secret, so every server shares it without a setting of its own, and changing that secret ends every link.
 */
public final class PhotoLinks {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String PURPOSE = "visit-photo-links";

    private final SecretKeySpec key;
    private final long windowSeconds;
    private final Clock clock;

    public PhotoLinks(String secret, Duration lifetime, Clock clock) {
        Objects.requireNonNull(secret, "secret");
        this.key = new SecretKeySpec(hmac(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM),
                PURPOSE), ALGORITHM);
        this.windowSeconds = lifetime.toSeconds();
        this.clock = clock;
        if (windowSeconds < 1) {
            throw new IllegalArgumentException("A photo link must last at least a second");
        }
    }

    /** The photo's link now, relative to the server ({@code /api/v1/visit-photos/{id}?expires=…&signature=…}). */
    public String link(String photoId) {
        long now = clock.instant().getEpochSecond();
        long expires = (Math.floorDiv(now, windowSeconds) + 2) * windowSeconds;
        return "/api/v1/visit-photos/" + photoId + "?expires=" + expires + "&signature=" + signature(photoId, expires);
    }

    /** The link was made here for this photo and hasn't run out. */
    public boolean valid(String photoId, long expires, String signature) {
        long now = clock.instant().getEpochSecond();
        if (photoId == null || signature == null || now >= expires || expires - now > 2 * windowSeconds) {
            return false;
        }
        return MessageDigest.isEqual(signature(photoId, expires).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    private String signature(String photoId, long expires) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, photoId + "\n" + expires));
    }

    private static byte[] hmac(SecretKeySpec key, String text) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is missing from this Java", e);
        }
    }
}
