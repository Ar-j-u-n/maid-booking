package com.example.maidbooking.domain.location;

import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Someone asking to hear when we arrive in their city. {@code city} is as they typed it; {@code cityId} is the
 * catalogue city it matched (by name, then pincode), or null. {@code pincode}, {@code mobile} and
 * {@code accountId} (when they were signed in) are optional.
 */
public record WaitlistEntry(
        String id,
        String city,
        String cityId,
        String pincode,
        String mobile,
        String accountId,
        Instant createdAt) {

    private static final Pattern PINCODE = Pattern.compile("[1-9][0-9]{5}");

    public WaitlistEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(createdAt, "createdAt");
        city = city == null ? "" : city.trim().replaceAll("\\s+", " ");
        if (city.length() < 2 || city.length() > 60) {
            throw new ValidationException("city: enter your city, 2 to 60 characters");
        }
        if (pincode != null && !pincode.isBlank()) {
            pincode = pincode.replace(" ", "").trim();
            if (!PINCODE.matcher(pincode).matches()) {
                throw new ValidationException("pincode: enter the 6-digit pincode");
            }
        } else {
            pincode = null;
        }
        mobile = mobile == null || mobile.isBlank() ? null : MobileNumbers.normalize(mobile, "mobile");
    }

    public static WaitlistEntry create(String city, String pincode, String mobile, String accountId, Instant now) {
        String typed = city == null ? null : city.trim();
        String cityId = Cities.match(typed, pincode, null, null).map(City::id).orElse(null);
        return new WaitlistEntry(UUID.randomUUID().toString(), typed, cityId, pincode, mobile, accountId, now);
    }

    /** What entries are counted under: the catalogue id, or the typed name in lower case. */
    public String key() {
        return cityId != null ? cityId : city.toLowerCase(java.util.Locale.ROOT);
    }
}
