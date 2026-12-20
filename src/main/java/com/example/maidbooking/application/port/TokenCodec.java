package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.Role;
import java.time.Instant;
import java.util.Optional;

/** Turns a session into a signed bearer token and back. A token that is forged, altered or expired reads as empty. */
public interface TokenCodec {

    String issue(Claims claims);

    Optional<Claims> read(String token, Instant now);

    /**
     * @param sessionSecret the secret only the token carries; the session's id is its hash
     *                      ({@link com.example.maidbooking.domain.account.Session#idFor})
     */
    record Claims(String sessionSecret, String accountId, Role role, Instant expiresAt) {
    }
}
