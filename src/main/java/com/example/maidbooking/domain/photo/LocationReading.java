package com.example.maidbooking.domain.photo;

import com.example.maidbooking.domain.change.VisitLocation;
import com.example.maidbooking.domain.shared.ValidationException;

/**
 * One location fix as the professional's phone reported it. {@code mocked} is the phone's own word that the fix came
 * from a fake-location app or a simulator (Android {@code Location.isMock}, iOS {@code isSimulatedBySoftware}); a
 * phone that can't tell says false. {@code accuracyMeters} when the phone says how sure it is.
 */
public record LocationReading(double lat, double lng, Double accuracyMeters, boolean mocked) {

    public LocationReading {
        if (!Double.isFinite(lat) || lat < -90 || lat > 90 || !Double.isFinite(lng) || lng < -180 || lng > 180) {
            throw ValidationException.field("lat", "lat must be -90 to 90 and lng -180 to 180");
        }
        if (accuracyMeters != null && (!Double.isFinite(accuracyMeters) || accuracyMeters < 0
                || accuracyMeters > VisitLocation.MAX_ACCURACY_METERS)) {
            throw ValidationException.field("accuracyMeters",
                    "accuracyMeters must be 0 to " + (int) VisitLocation.MAX_ACCURACY_METERS);
        }
    }

    /** A reading from the parts of a request; null when it carries no position (both or neither of lat and lng). */
    public static LocationReading of(Double lat, Double lng, Double accuracyMeters, Boolean mocked) {
        if (lat == null && lng == null) {
            return null;
        }
        if (lat == null || lng == null) {
            throw ValidationException.field("lat", "lat and lng come together");
        }
        return new LocationReading(lat, lng, accuracyMeters, Boolean.TRUE.equals(mocked));
    }
}
