package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.TrackingRules;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code tracking.*}: following a professional to the door; see {@link TrackingRules}. */
@ConfigurationProperties(prefix = "tracking")
public record TrackingProperties(Integer freshSeconds, Double cityKmh, Integer soonMinutes, Integer refreshSeconds,
                                 Long sweepSeconds) {

    /** The rules, with the standard value for anything not set. */
    public TrackingRules rules() {
        TrackingRules standard = TrackingRules.standard();
        return new TrackingRules(
                freshSeconds == null ? standard.freshSeconds() : freshSeconds,
                cityKmh == null ? standard.cityKmh() : cityKmh,
                soonMinutes == null ? standard.soonMinutes() : soonMinutes,
                refreshSeconds == null ? standard.refreshSeconds() : refreshSeconds);
    }

    /** How often stale points and points of visits that moved on are forgotten; 0 turns it off. */
    public long sweepEverySeconds() {
        return sweepSeconds == null ? 30 : sweepSeconds;
    }
}
