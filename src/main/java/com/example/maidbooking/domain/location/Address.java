package com.example.maidbooking.domain.location;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A customer's saved address. {@code house} (flat or house number), {@code area} and a 6-digit {@code pincode}
 * (not starting with 0) are required; {@code city} is a {@link Cities} id, or null for a place outside the
 * catalogue; {@code street}, {@code landmark}, {@code lat} and {@code lng} are optional ({@code lat} and
 * {@code lng} together). {@code name} is the customer's own name for it ("Mum's place"), optional. Immutable.
 *
 * <p>Every field is checked at once: a bad address is refused with each wrong field's message
 * ({@link ValidationException#fieldErrors()}).
 */
public record Address(
        String id,
        String accountId,
        AddressLabel label,
        String house,
        String street,
        String area,
        String landmark,
        String city,
        String pincode,
        Double lat,
        Double lng,
        Instant createdAt,
        Instant updatedAt,
        String name) {

    private static final Pattern PINCODE = Pattern.compile("[1-9][0-9]{5}");
    public static final int NAME_MAX = 30;

    public Address {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(createdAt, "createdAt");
        updatedAt = updatedAt == null ? createdAt : updatedAt;
        label = label == null ? AddressLabel.OTHER : label;
        Map<String, String> errors = new LinkedHashMap<>();
        house = required(house, 1, 80, "house", "Enter the flat or house number, up to 80 characters", errors);
        street = optional(street, "street", 120, errors);
        area = required(area, 2, 80, "area", "Enter the area, 2 to 80 characters", errors);
        landmark = optional(landmark, "landmark", 80, errors);
        String cityId = null;
        if (city != null && !city.isBlank()) {
            cityId = Cities.byId(city).map(City::id).orElse(null);
            if (cityId == null) {
                errors.put("city", "Pick a city from the list");
            }
        }
        city = cityId;
        String digits = pincode == null ? "" : pincode.replace(" ", "").trim();
        if (!PINCODE.matcher(digits).matches()) {
            errors.put("pincode", "Enter the 6-digit pincode");
        }
        pincode = digits;
        if ((lat == null) != (lng == null)) {
            errors.put("lat", "Send lat and lng together");
        } else if (lat != null && (lat.isNaN() || lat < -90 || lat > 90 || lng.isNaN() || lng < -180 || lng > 180)) {
            errors.put("lat", "That is not a valid location");
        }
        name = optional(name, "name", NAME_MAX, errors);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
    }

    public Address(String id, String accountId, AddressLabel label, String house, String street, String area,
                   String landmark, String city, String pincode, Double lat, Double lng, Instant createdAt,
                   Instant updatedAt) {
        this(id, accountId, label, house, street, area, landmark, city, pincode, lat, lng, createdAt, updatedAt,
                null);
    }

    /**
     * A new address. Without a {@code city}, it is found from the pincode, then the location; it stays null
     * for a place outside the catalogue.
     */
    public static Address create(String accountId, AddressLabel label, String house, String street, String area,
                                 String landmark, String city, String pincode, Double lat, Double lng, Instant now) {
        return create(accountId, label, null, house, street, area, landmark, city, pincode, lat, lng, now);
    }

    /** As above, with the customer's own name for the place (optional). */
    public static Address create(String accountId, AddressLabel label, String name, String house, String street,
                                 String area, String landmark, String city, String pincode, Double lat, Double lng,
                                 Instant now) {
        return new Address(UUID.randomUUID().toString(), accountId, label, house, street, area, landmark,
                cityFor(city, pincode, lat, lng), pincode, lat, lng, now, now, name);
    }

    /** The same address (id, owner, created) with every field replaced. */
    public Address replacedBy(AddressLabel newLabel, String newHouse, String newStreet, String newArea,
                              String newLandmark, String newCity, String newPincode, Double newLat, Double newLng,
                              Instant now) {
        return replacedBy(newLabel, null, newHouse, newStreet, newArea, newLandmark, newCity, newPincode, newLat,
                newLng, now);
    }

    public Address replacedBy(AddressLabel newLabel, String newName, String newHouse, String newStreet,
                              String newArea, String newLandmark, String newCity, String newPincode, Double newLat,
                              Double newLng, Instant now) {
        return new Address(id, accountId, newLabel, newHouse, newStreet, newArea, newLandmark,
                cityFor(newCity, newPincode, newLat, newLng), newPincode, newLat, newLng, createdAt, now, newName);
    }

    private static String cityFor(String city, String pincode, Double lat, Double lng) {
        if (city != null && !city.isBlank()) {
            return city;
        }
        return Cities.match(null, pincode, lat, lng).map(City::id).orElse(null);
    }

    private static String required(String value, int min, int max, String field, String message,
                                   Map<String, String> errors) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() < min || trimmed.length() > max) {
            errors.put(field, message);
        }
        return trimmed;
    }

    private static String optional(String value, String field, int max, Map<String, String> errors) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            errors.put(field, "Use at most " + max + " characters");
        }
        return trimmed;
    }
}
