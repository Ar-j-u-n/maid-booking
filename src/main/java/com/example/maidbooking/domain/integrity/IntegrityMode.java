package com.example.maidbooking.domain.integrity;

import java.util.Locale;

/** What the server does about one {@link IntegrityAction}. */
public enum IntegrityMode {
    /** Nothing: the request goes ahead and nothing is checked or written. */
    OFF,
    /** The phone is checked and the verdict written to the log and the audit trail; the request goes ahead anyway. */
    RECORD,
    /** As {@link #RECORD}, and a request without a passing verdict is refused (403 {@code DEVICE_CHECK_FAILED}). */
    BLOCK;

    /** Reads {@code off}, {@code record} or {@code block}, in any case. */
    public static IntegrityMode parse(String text) {
        if (text != null) {
            for (IntegrityMode mode : values()) {
                if (mode.name().equalsIgnoreCase(text.trim())) {
                    return mode;
                }
            }
        }
        throw new IllegalArgumentException("Unknown integrity mode '" + text + "': use \"off\", \"record\" or"
                + " \"block\", in quotes (YAML reads a bare off as false)");
    }

    /** The word in application.yml. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
