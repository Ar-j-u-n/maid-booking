package com.example.maidbooking.domain.account;

import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.MobileNumbers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * A one-time code sent to a mobile number. Only a hash of the code is kept. A challenge allows
 * {@link #MAX_ATTEMPTS} tries before it expires, and can be used once.
 */
public record OtpChallenge(
        String id,
        Role role,
        String mobile,
        String codeHash,
        Instant createdAt,
        Instant expiresAt,
        int attempts,
        Instant usedAt) {

    public static final int MAX_ATTEMPTS = 5;

    public OtpChallenge {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        mobile = MobileNumbers.normalize(mobile, "mobile");
        Objects.requireNonNull(codeHash, "codeHash");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public static OtpChallenge issue(Role role, String mobile, String code, Instant now, Duration validFor) {
        String id = UUID.randomUUID().toString();
        return new OtpChallenge(id, role, mobile, hash(id, code), now, now.plus(validFor), 0, null);
    }

    /**
     * Checks a code. Returns the challenge marked used when it matches; throws with the reason otherwise
     * (the caller saves {@link #failedAttempt()} first so a wrong guess still counts).
     */
    public OtpChallenge verify(String code, Instant now) {
        if (usedAt != null) {
            throw new ConflictException("This code was already used: ask for a new one", "OTP_USED");
        }
        if (!now.isBefore(expiresAt)) {
            throw new ConflictException("This code has expired: ask for a new one", "OTP_EXPIRED");
        }
        if (attempts >= MAX_ATTEMPTS) {
            throw new ConflictException("Too many wrong codes: ask for a new one", "OTP_TOO_MANY_ATTEMPTS");
        }
        if (code == null || !MessageDigest.isEqual(hash(id, code.trim()).getBytes(StandardCharsets.UTF_8),
                codeHash.getBytes(StandardCharsets.UTF_8))) {
            int left = MAX_ATTEMPTS - attempts - 1;
            throw new ConflictException(left > 0 ? "Wrong code: " + left + " tries left"
                    : "Wrong code: ask for a new one", "OTP_WRONG");
        }
        return new OtpChallenge(id, role, mobile, codeHash, createdAt, expiresAt, attempts + 1, now);
    }

    public OtpChallenge failedAttempt() {
        return new OtpChallenge(id, role, mobile, codeHash, createdAt, expiresAt, attempts + 1, usedAt);
    }

    private static String hash(String salt, String code) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((salt + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
