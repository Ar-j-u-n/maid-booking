package com.example.maidbooking.application;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;

/**
 * How a customer follows their professional to the door. Set in {@code tracking.*}.
 *
 * @param freshSeconds   a point older than this isn't shown: the map says the location isn't live
 * @param cityKmh        the speed assumed through the city, for "About 12 min away" (straight line, so a guide)
 * @param soonMinutes    an accepted visit starting within this long shows on the customer's Home
 * @param refreshSeconds how often an open map asks again (the apps poll; see {@link VisitTracking})
 */
public record TrackingRules(int freshSeconds, double cityKmh, int soonMinutes, int refreshSeconds) {

    public TrackingRules {
        if (freshSeconds < 10 || cityKmh <= 0 || !Double.isFinite(cityKmh) || soonMinutes < 0 || refreshSeconds < 1) {
            throw new ValidationException("Tracking rules are out of range");
        }
    }

    public static TrackingRules standard() {
        return new TrackingRules(180, 18, 120, 10);
    }

    public Duration fresh() {
        return Duration.ofSeconds(freshSeconds);
    }

    public Duration soon() {
        return Duration.ofMinutes(soonMinutes);
    }

    /** Whole minutes to cover {@code km} at the city speed; at least 1. */
    public int etaMinutes(double km) {
        return (int) Math.max(1, Math.ceil(km / cityKmh * 60));
    }
}
