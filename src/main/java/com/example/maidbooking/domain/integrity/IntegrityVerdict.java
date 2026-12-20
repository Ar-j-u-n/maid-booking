package com.example.maidbooking.domain.integrity;

import java.util.Objects;

/**
 * What is known about the phone behind one request.
 *
 * @param outcome what the check found
 * @param reason  a short, loggable explanation (never the token); empty when there is nothing to add
 */
public record IntegrityVerdict(Outcome outcome, String reason) {

    public enum Outcome {
        /** The platform vouched for a real phone running our unmodified app. */
        PASSED,
        /** The platform answered, and the answer was no (rooted, emulator, modified app, replayed token...). */
        FAILED,
        /** The app sent no attestation token. */
        MISSING,
        /** No verifier is set up on this server, so a token couldn't be checked. */
        NOT_CONFIGURED
    }

    public IntegrityVerdict {
        Objects.requireNonNull(outcome, "outcome");
        reason = reason == null ? "" : reason;
    }

    public static IntegrityVerdict pass() {
        return new IntegrityVerdict(Outcome.PASSED, "");
    }

    public static IntegrityVerdict fail(String reason) {
        return new IntegrityVerdict(Outcome.FAILED, reason);
    }

    public static IntegrityVerdict missing() {
        return new IntegrityVerdict(Outcome.MISSING, "no attestation token");
    }

    public static IntegrityVerdict notConfigured() {
        return new IntegrityVerdict(Outcome.NOT_CONFIGURED, "no attestation verifier on this server");
    }

    public boolean isPass() {
        return outcome == Outcome.PASSED;
    }
}
