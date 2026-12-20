package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.WaitlistRepository;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.location.WaitlistEntry;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Where we work: the city list with what is served (a city with at least one approved professional), finding
 * the city for a place, and the waitlist of people asking us to come to theirs.
 */
public final class CityService {

    /** The longest street, area, city or pincode a caller may send to {@link #resolve}. */
    private static final int MAX_PART = 120;

    /** A catalogue city and how many approved professionals it has. */
    public record CityStatus(City city, boolean served, long professionals) {
    }

    /** What the device's geocoder found under the map pin; every part optional. */
    public record Place(Double lat, Double lng, String street, String area, String city, String pincode) {
    }

    /**
     * The place read for the apps. {@code cityId} is null when it isn't in our list; {@code served} when the city
     * has professionals; {@code notice} says why not, as a sentence.
     */
    public record PlaceView(String area, String street, String cityId, String cityName, String pincode, Double lat,
                            Double lng, boolean served, String title, String subtitle, String notice) {
    }

    /** One line of the admin dashboard: how many asked for this city. {@code cityId} is null off the list. */
    public record WaitlistCount(String cityId, String city, long count) {
    }

    private final MaidRepository maids;
    private final WaitlistRepository waitlist;
    private final AuditTrail audit;
    private final Clock clock;

    public CityService(MaidRepository maids, WaitlistRepository waitlist, AuditTrail audit, Clock clock) {
        this.maids = maids;
        this.waitlist = waitlist;
        this.audit = audit;
        this.clock = clock;
    }

    /** The whole catalogue, served cities first, otherwise in catalogue order. */
    public List<CityStatus> cities() {
        Map<String, Long> counts = professionalsByCity();
        return Cities.all().stream()
                .map(city -> status(city, counts))
                .sorted(Comparator.comparing((CityStatus s) -> !s.served()))
                .toList();
    }

    /**
     * The catalogue city for a place: by name or alias, else pincode, else the nearest centre within 40 km.
     * 404 CITY_UNKNOWN when none matches.
     */
    public CityStatus match(String name, String pincode, Double lat, Double lng) {
        boolean hasName = name != null && !name.isBlank();
        boolean hasPincode = pincode != null && !pincode.isBlank();
        if ((lat == null) != (lng == null)) {
            throw new ValidationException("lat: send lat and lng together");
        }
        if (!hasName && !hasPincode && lat == null) {
            throw new ValidationException("name: send a name, a pincode or lat and lng");
        }
        if (lat != null && (lat.isNaN() || lat < -90 || lat > 90 || lng.isNaN() || lng < -180 || lng > 180)) {
            throw new ValidationException("lat: not a valid location");
        }
        Optional<City> city = Cities.match(name, pincode, lat, lng);
        return city.map(c -> status(c, professionalsByCity()))
                .orElseThrow(() -> NotFoundException.withCode(Words.say("city.thisPlaceNotOur"),
                        "CITY_UNKNOWN"));
    }

    /**
     * Finds the city for a pinned place (by name or alias, else pincode, else the nearest centre) and writes it
     * up for the address form. Not finding one is an answer, not an error.
     */
    public PlaceView resolve(Place place) {
        if (place == null) {
            throw ValidationException.field("lat", Words.say("city.sendPlaceUnderPin"));
        }
        Double lat = place.lat();
        Double lng = place.lng();
        if ((lat == null) != (lng == null)) {
            throw ValidationException.field("lat", Words.say("city.sendLatLngTogether"));
        }
        if (lat != null && (lat.isNaN() || lat < -90 || lat > 90 || lng.isNaN() || lng < -180 || lng > 180)) {
            throw ValidationException.field("lat", Words.say("city.thatNotValidLocation"));
        }
        String street = clean(place.street());
        String area = clean(place.area());
        String typedCity = clean(place.city());
        String pincode = clean(place.pincode());
        if (pincode != null) {
            pincode = pincode.replace(" ", "");
        }
        if (lat == null && street == null && area == null && typedCity == null && pincode == null) {
            throw ValidationException.field("lat", Words.say("city.sendPlaceUnderPin"));
        }
        Optional<City> city = Cities.match(typedCity, pincode, lat, lng);
        boolean served = city.map(c -> professionalsByCity().getOrDefault(c.id(), 0L) > 0).orElse(false);
        String cityName = city.map(City::name).orElse(typedCity);
        String title = area != null ? area : street != null ? street : cityName != null ? cityName : Words.say("city.pinnedLocation");
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (street != null) {
            parts.add(street);
        }
        if (area != null) {
            parts.add(area);
        }
        String cityLine = cityName == null ? pincode : pincode == null ? cityName : cityName + " " + pincode;
        if (cityLine != null) {
            parts.add(cityLine);
        }
        String subtitle = parts.isEmpty() ? Words.say("city.moveMapYourBuilding") : String.join(", ", parts);
        String notice = null;
        if (city.isEmpty()) {
            notice = "We don't serve " + (typedCity != null ? typedCity : "this place")
                    + " yet. We'll tell you when we arrive.";
        } else if (!served) {
            notice = "We're not in " + cityName + " yet. We'll tell you when we arrive.";
        }
        return new PlaceView(area, street, city.map(City::id).orElse(null), cityName, pincode, lat, lng, served,
                title, subtitle, notice);
    }

    /** Anyone can call resolve, and what they send is echoed back: tidy it and keep it to a sane length. */
    private static String clean(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String tidy = value.trim().replaceAll("\\s+", " ");
        return tidy.length() > MAX_PART ? tidy.substring(0, MAX_PART) : tidy;
    }

    /**
     * Asks to hear when we arrive. The same number (or signed-in account) asking again for the same city is
     * kept once; the first entry is returned.
     */
    public WaitlistEntry joinWaitlist(Principal me, String city, String pincode, String mobile) {
        WaitlistEntry entry = WaitlistEntry.create(city, pincode, mobile, me == null ? null : me.accountId(),
                clock.instant());
        Optional<WaitlistEntry> earlier = waitlist.findAll().stream()
                .filter(e -> e.key().equals(entry.key()))
                .filter(e -> entry.mobile() != null ? entry.mobile().equals(e.mobile())
                        : entry.accountId() != null && entry.accountId().equals(e.accountId()))
                .findFirst();
        if (earlier.isPresent()) {
            return earlier.get();
        }
        WaitlistEntry saved = waitlist.save(entry);
        audit.record(me, "WAITLIST_JOINED", "waitlist", saved.id(), Map.of("city", saved.key()));
        return saved;
    }

    /** Cities people asked for, most asked first (then by name). */
    public List<WaitlistCount> waitlistSummary() {
        Map<String, List<WaitlistEntry>> byKey = waitlist.findAll().stream()
                .collect(Collectors.groupingBy(WaitlistEntry::key, LinkedHashMap::new, Collectors.toList()));
        return byKey.values().stream()
                .map(entries -> {
                    WaitlistEntry first = entries.get(0);
                    String name = Cities.byId(first.cityId()).map(City::name).orElse(first.city());
                    return new WaitlistCount(first.cityId(), name, entries.size());
                })
                .sorted(Comparator.comparingLong(WaitlistCount::count).reversed()
                        .thenComparing(WaitlistCount::city, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private Map<String, Long> professionalsByCity() {
        return maids.findAll().stream().filter(Maid::isListed)
                .collect(Collectors.groupingBy(Maid::city, Collectors.counting()));
    }

    private static CityStatus status(City city, Map<String, Long> counts) {
        long professionals = counts.getOrDefault(city.id(), 0L);
        return new CityStatus(city, professionals > 0, professionals);
    }
}
