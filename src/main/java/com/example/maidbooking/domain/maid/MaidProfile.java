package com.example.maidbooking.domain.maid;

import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.List;

/**
 * What customers read before booking, plus the professional's own mobile number (her partner-app login).
 * Every field is optional; {@link #EMPTY} has none. {@code mobile} is stored as its bare 10 digits, or null.
 */
public record MaidProfile(String bio, List<String> languages, int experienceYears, int reviewCount, String mobile) {

    public static final MaidProfile EMPTY = new MaidProfile("", List.of(), 0, 0, null);

    public MaidProfile {
        bio = bio == null ? "" : bio.trim();
        if (bio.length() > 500) {
            throw new ValidationException("bio must be at most 500 characters");
        }
        languages = languages == null ? List.of()
                : languages.stream().filter(l -> l != null && !l.isBlank()).map(String::trim).toList();
        if (experienceYears < 0 || reviewCount < 0) {
            throw new ValidationException("experienceYears and reviewCount can't be negative");
        }
        mobile = mobile == null || mobile.isBlank() ? null : MobileNumbers.normalize(mobile, "mobile");
    }

    /** A profile without a mobile number. */
    public MaidProfile(String bio, List<String> languages, int experienceYears, int reviewCount) {
        this(bio, languages, experienceYears, reviewCount, null);
    }
}
