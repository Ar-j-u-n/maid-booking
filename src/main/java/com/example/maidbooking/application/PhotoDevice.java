package com.example.maidbooking.application;

/**
 * The phone a visit photo came from, as the request's device details name it ({@code ClientInfo.device()}:
 * "samsung SM-S911B", "Apple iPhone15,2"): kept to letters, digits, spaces and {@code . - _ ( ) , +}, at most {@value #MAX_LENGTH} characters,
 * "Unknown device" when missing. The app says it, so it is a clue for the support team, not proof.
 */
public final class PhotoDevice {

    public static final String UNKNOWN = "Unknown device";
    static final int MAX_LENGTH = 60;

    private PhotoDevice() {
    }

    /** The header's value made safe to store and print on a photo. */
    public static String describe(String header) {
        if (header == null) {
            return UNKNOWN;
        }
        String clean = header.replaceAll("[^\\p{L}\\p{N} ._()\\-,+]", " ").replaceAll("\\s+", " ").strip();
        if (clean.length() > MAX_LENGTH) {
            clean = clean.substring(0, MAX_LENGTH).strip();
        }
        return clean.isEmpty() ? UNKNOWN : clean;
    }
}
