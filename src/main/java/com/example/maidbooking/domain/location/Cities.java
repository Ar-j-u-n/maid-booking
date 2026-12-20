package com.example.maidbooking.domain.location;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The 30 cities the apps know (docs/PAN_INDIA.md in the apps' repository; {@code Cities.kt} in the apps' core
 * module is kept identical). A city is <em>served</em> when it has at least one approved professional; that is
 * worked out from the professionals, not stored here.
 *
 * <p>Finding the city for a place: by name or alias (case and punctuation ignored); otherwise by the first three
 * digits of the pincode; otherwise the nearest centre within {@value #NEAREST_KM} km. Anything else is not in
 * the list.
 */
public final class Cities {

    /** Where older records without a city are. */
    public static final String DEFAULT_ID = "bengaluru";

    /** How far from a city's centre a point still counts as that city. */
    public static final double NEAREST_KM = 40;

    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final Pattern PINCODE = Pattern.compile("[1-9][0-9]{5}");

    private static final List<City> ALL = List.of(
            city("bengaluru", "Bengaluru", "Karnataka", List.of("Bangalore"), List.of("560", "562"), 12.9716, 77.5946),
            city("mumbai", "Mumbai", "Maharashtra", List.of("Bombay", "Thane", "Navi Mumbai"), List.of("400", "401"),
                    19.0760, 72.8777),
            city("delhi", "Delhi", "Delhi", List.of("New Delhi"), List.of("110"), 28.6139, 77.2090),
            city("gurugram", "Gurugram", "Haryana", List.of("Gurgaon"), List.of("122"), 28.4595, 77.0266),
            city("noida", "Noida", "Uttar Pradesh", List.of("Greater Noida", "Ghaziabad"), List.of("201"),
                    28.5355, 77.3910),
            city("hyderabad", "Hyderabad", "Telangana", List.of("Secunderabad"), List.of("500", "501", "502"),
                    17.3850, 78.4867),
            city("chennai", "Chennai", "Tamil Nadu", List.of("Madras"), List.of("600", "601", "603"), 13.0827, 80.2707),
            city("pune", "Pune", "Maharashtra", List.of("Poona", "Pimpri-Chinchwad"), List.of("411", "412"),
                    18.5204, 73.8567),
            city("kolkata", "Kolkata", "West Bengal", List.of("Calcutta", "Howrah"), List.of("700", "711"),
                    22.5726, 88.3639),
            city("ahmedabad", "Ahmedabad", "Gujarat", List.of("Amdavad", "Gandhinagar"), List.of("380", "382"),
                    23.0225, 72.5714),
            city("jaipur", "Jaipur", "Rajasthan", List.of(), List.of("302", "303"), 26.9124, 75.7873),
            city("lucknow", "Lucknow", "Uttar Pradesh", List.of(), List.of("226"), 26.8467, 80.9462),
            city("chandigarh", "Chandigarh", "Chandigarh", List.of("Mohali", "Panchkula"), List.of("160"),
                    30.7333, 76.7794),
            city("kochi", "Kochi", "Kerala", List.of("Cochin", "Ernakulam"), List.of("682", "683"), 9.9312, 76.2673),
            city("indore", "Indore", "Madhya Pradesh", List.of(), List.of("452", "453"), 22.7196, 75.8577),
            city("bhopal", "Bhopal", "Madhya Pradesh", List.of(), List.of("462"), 23.2599, 77.4126),
            city("coimbatore", "Coimbatore", "Tamil Nadu", List.of("Kovai"), List.of("641"), 11.0168, 76.9558),
            city("nagpur", "Nagpur", "Maharashtra", List.of(), List.of("440", "441"), 21.1458, 79.0882),
            city("surat", "Surat", "Gujarat", List.of(), List.of("394", "395"), 21.1702, 72.8311),
            city("vadodara", "Vadodara", "Gujarat", List.of("Baroda"), List.of("390", "391"), 22.3072, 73.1812),
            city("visakhapatnam", "Visakhapatnam", "Andhra Pradesh", List.of("Vizag"), List.of("530", "531"),
                    17.6868, 83.2185),
            city("thiruvananthapuram", "Thiruvananthapuram", "Kerala", List.of("Trivandrum"), List.of("695"),
                    8.5241, 76.9366),
            city("mysuru", "Mysuru", "Karnataka", List.of("Mysore"), List.of("570"), 12.2958, 76.6394),
            city("mangaluru", "Mangaluru", "Karnataka", List.of("Mangalore"), List.of("575"), 12.9141, 74.8560),
            city("bhubaneswar", "Bhubaneswar", "Odisha", List.of(), List.of("751"), 20.2961, 85.8245),
            city("patna", "Patna", "Bihar", List.of(), List.of("800", "801"), 25.5941, 85.1376),
            city("guwahati", "Guwahati", "Assam", List.of(), List.of("781"), 26.1445, 91.7362),
            city("dehradun", "Dehradun", "Uttarakhand", List.of(), List.of("248"), 30.3165, 78.0322),
            city("goa", "Goa", "Goa", List.of("Panaji", "Panjim", "Margao", "Vasco da Gama"), List.of("403"),
                    15.4909, 73.8278),
            city("nashik", "Nashik", "Maharashtra", List.of("Nasik"), List.of("422"), 19.9975, 73.7898));

    private static final Map<String, City> BY_ID = new LinkedHashMap<>();
    private static final Map<String, City> BY_NAME = new LinkedHashMap<>();
    private static final Map<String, City> BY_PREFIX = new LinkedHashMap<>();

    static {
        for (City city : ALL) {
            BY_ID.put(city.id(), city);
            BY_NAME.put(key(city.id()), city);
            BY_NAME.put(key(city.name()), city);
            city.aliases().forEach(alias -> BY_NAME.put(key(alias), city));
            city.pincodePrefixes().forEach(prefix -> BY_PREFIX.put(prefix, city));
        }
    }

    private Cities() {
    }

    /** The whole catalogue, in the order of the table. */
    public static List<City> all() {
        return ALL;
    }

    public static Optional<City> byId(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(BY_ID.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    /** By id, name or alias, ignoring case, spaces and punctuation ("navi-mumbai" is Mumbai). */
    public static Optional<City> byName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String key = key(name);
        return key.isEmpty() ? Optional.empty() : Optional.ofNullable(BY_NAME.get(key));
    }

    /** By the first three digits of a 6-digit pincode (spaces allowed, as in "560 038"). */
    public static Optional<City> byPincode(String pincode) {
        if (pincode == null) {
            return Optional.empty();
        }
        String digits = pincode.replace(" ", "").trim();
        if (!PINCODE.matcher(digits).matches()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_PREFIX.get(digits.substring(0, 3)));
    }

    /** The city whose centre is closest to the point, if it is within {@value #NEAREST_KM} km. */
    public static Optional<City> nearest(double lat, double lng) {
        return ALL.stream()
                .map(city -> Map.entry(city, distanceKm(lat, lng, city.lat(), city.lng())))
                .filter(entry -> entry.getValue() <= NEAREST_KM)
                .min(Comparator.comparingDouble(Map.Entry::getValue))
                .map(Map.Entry::getKey);
    }

    /**
     * The catalogue city for a place: by name, else by pincode, else by the nearest centre. Any part may be
     * null; {@code lat} and {@code lng} are used only together.
     */
    public static Optional<City> match(String name, String pincode, Double lat, Double lng) {
        Optional<City> found = byName(name);
        if (found.isEmpty()) {
            found = byPincode(pincode);
        }
        if (found.isEmpty() && lat != null && lng != null) {
            found = nearest(lat, lng);
        }
        return found;
    }

    /** A catalogue id for an id, name or alias; {@code field} names the input in the error. */
    public static City require(String idOrName, String field) {
        return byId(idOrName).or(() -> byName(idOrName))
                .orElseThrow(() -> new ValidationException(field + ": pick a city from the list"));
    }

    /** Great-circle distance (haversine). */
    public static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Lower case, letters and digits only. */
    static String key(String value) {
        StringBuilder out = new StringBuilder();
        value.trim().toLowerCase(Locale.ROOT).codePoints()
                .filter(Character::isLetterOrDigit)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    private static City city(String id, String name, String state, List<String> aliases, List<String> prefixes,
                             double lat, double lng) {
        return new City(id, name, state, aliases, prefixes, lat, lng);
    }
}
