package com.example.maidbooking.domain.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

/**
 * One signed-in device. Its token is valid until it expires or the session is revoked (sign-out, deletion).
 *
 * <p>The token carries a random secret; the server keeps only its SHA-256 hash, which is the session's {@code id}
 * (see {@link #idFor}). So whoever reads the stored sessions can't turn them back into tokens.
 *
 * <p>It also keeps what the app last said about the phone ({@link ClientInfo}), written when it signs in and again
 * whenever its last use is, so the admin portal can list an account's signed-in devices. It goes when the session
 * does.
 *
 * @param lastSeenAt the last time a request used it, to the minutes the server records it in; null if never
 * @param client     the app and phone as of {@code lastSeenAt}; {@link ClientInfo#UNKNOWN} if it never said
 */
public record Session(String id, String accountId, Role role, Instant createdAt, Instant expiresAt, Instant revokedAt,
                      Instant lastSeenAt, ClientInfo client) {

    /** How many characters of the id the admin portal sees ({@link #handle()}). */
    private static final int HANDLE_LENGTH = 16;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET_BYTES = 32;

    public Session {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        client = client == null ? ClientInfo.UNKNOWN : client;
    }

    /** A new session and the secret its token carries. The secret is never stored: hand it out once, in the token. */
    public record Opened(Session session, String secret) {

        @Override
        public String toString() {
            return "Opened[session=" + session.id() + "]";
        }
    }

    public static Opened open(Account account, Instant now, Duration validFor, ClientInfo client) {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Session session = new Session(idFor(secret), account.id(), account.role(), now, now.plus(validFor), null, now,
                client);
        return new Opened(session, secret);
    }

    /** The id of the session whose token carries {@code secret}: its SHA-256, in lower-case hex. */
    public static String idFor(String secret) {
        Objects.requireNonNull(secret, "secret");
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this Java runtime", e);
        }
    }

    /**
     * A short name for this session that is safe to show and send to the admin portal: the start of its id, which is
     * itself only a hash. Enough to tell an account's sessions apart and to sign one out.
     */
    public String handle() {
        return id.substring(0, Math.min(HANDLE_LENGTH, id.length()));
    }

    public boolean isValidAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    /** Whether it can be forgotten: revoked, or expired by {@code now}. */
    public boolean hasEndedBy(Instant now) {
        return revokedAt != null || !now.isBefore(expiresAt);
    }

    public Session revoke(Instant now) {
        return revokedAt != null ? this : new Session(id, accountId, role, createdAt, expiresAt, now, lastSeenAt,
                client);
    }

    /** Used at {@code now} by {@code by}; an app that said nothing about itself leaves the stored details alone. */
    public Session seen(Instant now, ClientInfo by) {
        return new Session(id, accountId, role, createdAt, expiresAt, revokedAt, now,
                by != null && by.isKnown() ? by : client);
    }
}
