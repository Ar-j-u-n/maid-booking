package com.example.maidbooking.application.port;

import java.util.List;

/**
 * Turns an uploaded picture into the one the server keeps: decoded (JPEG or PNG only), shrunk when it is larger than
 * {@code maxSide} on its longest side, stamped with {@code lines} in a band along the bottom, and written afresh as a
 * JPEG, so nothing the phone put in the file (location, camera, owner, thumbnails) survives.
 */
public interface PhotoProcessor {

    /** The server's picture: JPEG bytes and their size in pixels. */
    record Processed(byte[] jpeg, int width, int height) {
    }

    /**
     * Throws {@link com.example.maidbooking.domain.shared.ValidationException} on field {@code photo} when the bytes
     * aren't a picture it can read, or the picture is unreasonably large in pixels.
     */
    Processed stamp(byte[] picture, List<String> lines, int maxSide);
}
