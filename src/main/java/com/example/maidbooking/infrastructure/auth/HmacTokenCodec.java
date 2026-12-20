package com.example.maidbooking.infrastructure.auth;

import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.domain.account.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signed tokens in the standard JWT format (HS256): {@code sid} is the session's secret (the server keeps only its
 * hash), {@code sub} the account, {@code role} and {@code exp} as usual. The server still checks the session on every
 * request, so signing out or deleting an account ends its tokens at once.
 */
public final class HmacTokenCodec implements TokenCodec {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String HEADER = ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final ObjectMapper json = new ObjectMapper();

    public HmacTokenCodec(String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("auth.token-secret must be at least 32 bytes");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String issue(Claims claims) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sid", claims.sessionSecret());
        body.put("sub", claims.accountId());
        body.put("role", claims.role().name());
        body.put("exp", claims.expiresAt().getEpochSecond());
        try {
            String payload = ENCODER.encodeToString(json.writeValueAsBytes(body));
            String signed = HEADER + "." + payload;
            return signed + "." + ENCODER.encodeToString(sign(signed));
        } catch (Exception e) {
            throw new IllegalStateException("Could not issue a token", e);
        }
    }

    @Override
    public Optional<Claims> read(String token, Instant now) {
        if (token == null) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3 || !HEADER.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            byte[] expected = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expected, DECODER.decode(parts[2]))) {
                return Optional.empty();
            }
            JsonNode body = json.readTree(DECODER.decode(parts[1]));
            Instant expiresAt = Instant.ofEpochSecond(body.path("exp").asLong());
            if (!now.isBefore(expiresAt)) {
                return Optional.empty();
            }
            return Optional.of(new Claims(body.path("sid").asText(), body.path("sub").asText(),
                    Role.valueOf(body.path("role").asText()), expiresAt));
        } catch (IllegalArgumentException | java.io.IOException e) {
            return Optional.empty();
        }
    }

    private byte[] sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
