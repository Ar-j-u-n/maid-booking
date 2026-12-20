package com.example.maidbooking.domain.photo;

import java.time.Instant;
import java.util.Objects;

/**
 * The facts stamped on a visit photo, kept beside it so the support team can read them without opening the image:
 * when the server received it ({@code takenAt}, the server's clock, never the phone's), where the phone said it was
 * ({@code lat}, {@code lng}, {@code accuracyMeters}; all null when it sent no reading), whether the phone said that
 * reading was simulated ({@code mocked}), how far it was from the address's map point ({@code distanceMeters}, null
 * when either is unknown) and whether that is beyond the arrival distance ({@code far}), and the phone's own
 * manufacturer and model as its app reported them ({@code device}, "Unknown device" when it didn't).
 */
public record PhotoStamp(Instant takenAt, Double lat, Double lng, Double accuracyMeters, boolean mocked,
                         Integer distanceMeters, boolean far, String device) {

    public PhotoStamp {
        Objects.requireNonNull(takenAt, "takenAt");
        Objects.requireNonNull(device, "device");
        if ((lat == null) != (lng == null)) {
            throw new IllegalArgumentException("lat and lng come together");
        }
    }

    /** The phone sent where it was. */
    public boolean located() {
        return lat != null;
    }
}
