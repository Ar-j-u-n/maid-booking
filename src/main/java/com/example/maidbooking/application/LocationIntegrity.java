package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.photo.LocationReading;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Map;
import java.util.Objects;

/**
 * Whether a professional's location can be believed, for "On my way", "I've arrived" and the points sent on the way
 * (and, for the record, on every visit photo). Two checks, each with a {@link Mode}:
 *
 * <ul>
 *   <li><b>Mocked readings.</b> The phone says the fix came from a fake-location app or a simulator. Per action:
 *   {@code OFF} ignores it, {@code RECORD} lets it through and writes {@code MOCK_LOCATION} to the audit log,
 *   {@code BLOCK} refuses it (409 {@code MOCK_LOCATION}).</li>
 *   <li><b>Arriving far away.</b> "I've arrived" further than {@link Rules#arriveWithinMeters} (plus the reading's own
 *   accuracy, up to the same again) from the address's map point. {@code RECORD} writes {@code ARRIVED_FAR} (or
 *   {@code ARRIVED_UNLOCATED} when no reading came); {@code BLOCK} refuses it (409 {@code TOO_FAR_TO_ARRIVE}, or
 *   {@code LOCATION_NEEDED} without a reading). An address without a map point can't be checked and passes.</li>
 * </ul>
 *
 * <p>The modes are the same three words as the device integrity policy (off, record, block per action), so these
 * checks can become entries of that policy without changing their behaviour.
 */
public final class LocationIntegrity {

    /** What to do when a check fails. */
    public enum Mode { OFF, RECORD, BLOCK }

    /** The professional's actions that carry a location. */
    public enum Action { ON_THE_WAY, ARRIVED, LOCATION }

    /**
     * {@code onTheWay}, {@code arrived} and {@code location}: what a mocked reading does on each action;
     * {@code farArrival}: what arriving far from the address does; {@code arriveWithinMeters}: how far counts as there.
     */
    public record Rules(Mode onTheWay, Mode arrived, Mode location, Mode farArrival, int arriveWithinMeters) {

        public Rules {
            Objects.requireNonNull(onTheWay, "onTheWay");
            Objects.requireNonNull(arrived, "arrived");
            Objects.requireNonNull(location, "location");
            Objects.requireNonNull(farArrival, "farArrival");
            if (arriveWithinMeters < 50) {
                throw new ValidationException("visit-integrity.arrive-within-meters must be 50 or more");
            }
        }

        /** Production: a mocked or far-away arrival is refused; mocked points on the way are recorded. */
        public static Rules standard() {
            return new Rules(Mode.RECORD, Mode.BLOCK, Mode.RECORD, Mode.BLOCK, 500);
        }

        public Mode mocked(Action action) {
            return switch (action) {
                case ON_THE_WAY -> onTheWay;
                case ARRIVED -> arrived;
                case LOCATION -> location;
            };
        }
    }

    private final Rules rules;
    private final AuditTrail audit;

    public LocationIntegrity(Rules rules, AuditTrail audit) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.audit = audit;
    }

    public Rules rules() {
        return rules;
    }

    /**
     * Checks {@code reading} (null when the app sent none) before {@code action} on a visit of {@code booking}: refuses
     * it or records it as the rules say.
     */
    public void check(Principal me, Action action, Booking booking, String occurrenceId, LocationReading reading) {
        if (reading != null && reading.mocked()) {
            failed(rules.mocked(action), me, booking, "MOCK_LOCATION", Map.of("action", action.name(),
                            "occurrenceId", occurrenceId),
                    "Your phone says its location is simulated. Turn off any fake-location app and try again.",
                    "MOCK_LOCATION");
        }
        if (action != Action.ARRIVED || home(booking.customer()) == null) {
            return;
        }
        if (reading == null) {
            failed(rules.farArrival(), me, booking, "ARRIVED_UNLOCATED", Map.of("occurrenceId", occurrenceId),
                    "Turn on location so we can see you're at the address, then tap I've arrived again.",
                    "LOCATION_NEEDED");
            return;
        }
        Integer distance = distanceMeters(booking, reading);
        if (far(distance, reading)) {
            failed(rules.farArrival(), me, booking, "ARRIVED_FAR", Map.of("occurrenceId", occurrenceId,
                            "distanceMeters", String.valueOf(distance)),
                    "You're about " + Labels.distance(distance) + " from the address. Tap I've arrived when you're "
                            + "at the door.",
                    "TOO_FAR_TO_ARRIVE");
        }
    }

    /** Whole metres from the address's map point to the reading; null when either is unknown. */
    public Integer distanceMeters(Booking booking, LocationReading reading) {
        double[] home = home(booking.customer());
        if (home == null || reading == null) {
            return null;
        }
        return (int) Math.round(Cities.distanceKm(reading.lat(), reading.lng(), home[0], home[1]) * 1000);
    }

    /**
     * Beyond the arrival distance: further than {@link Rules#arriveWithinMeters} plus the reading's accuracy (counted
     * up to the arrival distance again, so a vague fix gets the benefit of the doubt, but not without limit).
     */
    public boolean far(Integer distanceMeters, LocationReading reading) {
        if (distanceMeters == null) {
            return false;
        }
        double accuracy = reading.accuracyMeters() == null ? 0 : reading.accuracyMeters();
        return distanceMeters > rules.arriveWithinMeters() + Math.min(accuracy, rules.arriveWithinMeters());
    }

    private void failed(Mode mode, Principal me, Booking booking, String auditAction, Map<String, String> detail,
                        String message, String code) {
        switch (mode) {
            case OFF -> { }
            case RECORD -> audit.record(me, auditAction, "booking", booking.id(), detail);
            case BLOCK -> throw new ConflictException(message, code);
        }
    }

    private static double[] home(CustomerDetails customer) {
        return customer == null || customer.lat() == null ? null : new double[] {customer.lat(), customer.lng()};
    }
}
