package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.LocationIntegrity;
import com.example.maidbooking.application.LocationIntegrity.Mode;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code visit-integrity.*}: what a mocked location does on each of the professional's actions, what arriving far
 * from the address does, and how far counts as there; see {@link LocationIntegrity}. Anything not set takes the
 * production value ({@link LocationIntegrity.Rules#standard()}).
 */
@ConfigurationProperties(prefix = "visit-integrity")
public record VisitIntegrityProperties(MockedLocation mockedLocation, Mode farArrival, Integer arriveWithinMeters) {

    /** Per action: off, record or block. */
    public record MockedLocation(Mode onTheWay, Mode arrived, Mode location) {
    }

    public LocationIntegrity.Rules rules() {
        LocationIntegrity.Rules standard = LocationIntegrity.Rules.standard();
        MockedLocation mocked = mockedLocation == null ? new MockedLocation(null, null, null) : mockedLocation;
        return new LocationIntegrity.Rules(
                mocked.onTheWay() == null ? standard.onTheWay() : mocked.onTheWay(),
                mocked.arrived() == null ? standard.arrived() : mocked.arrived(),
                mocked.location() == null ? standard.location() : mocked.location(),
                farArrival == null ? standard.farArrival() : farArrival,
                arriveWithinMeters == null ? standard.arriveWithinMeters() : arriveWithinMeters);
    }
}
