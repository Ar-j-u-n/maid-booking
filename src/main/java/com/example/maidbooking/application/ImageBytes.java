package com.example.maidbooking.application;

/**
 * What kind of picture some bytes are, read from their first bytes (the file's signature), never from a name or the
 * type the sender claims. Only JPEG and PNG are pictures here.
 */
public final class ImageBytes {

    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";

    private ImageBytes() {
    }

    /** {@link #JPEG} or {@link #PNG}, or null for anything else. */
    public static String typeOf(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        if (startsWith(bytes, 0xFF, 0xD8, 0xFF)) {
            return JPEG;
        }
        if (startsWith(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return PNG;
        }
        return null;
    }

    private static boolean startsWith(byte[] bytes, int... magic) {
        if (bytes.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((bytes[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }
}
