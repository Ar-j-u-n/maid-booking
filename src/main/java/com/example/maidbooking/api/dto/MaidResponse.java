package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code city} is a catalogue id and {@code cityName} its display name; {@code locality} is the area they work
 * from. {@code serviceRates} has the hourly rate for every skill they offer (their own rate or the base rate).
 * {@code mobile} is their partner-app login (10 digits). It is sent only to the professional themselves and to
 * admins ({@link #forOwner}); everyone else gets null, and the same goes for {@code openToBoosts} (whether they may
 * be asked for boosted visits outside their hours).
 */
public record MaidResponse(
        String id,
        String name,
        String locality,
        String city,
        String cityName,
        Set<Skill> skills,
        BigDecimal hourlyRate,
        Map<Skill, BigDecimal> serviceRates,
        Gender gender,
        double rating,
        int reviewCount,
        int experienceYears,
        List<String> languages,
        String bio,
        String timeZone,
        List<AvailabilityWindowDto> availability,
        String mobile,
        Boolean openToBoosts) {

    /** For customers and the public: no mobile number. */
    public static MaidResponse from(Maid maid) {
        return build(maid, false);
    }

    /** For the professional themselves and admins. */
    public static MaidResponse forOwner(Maid maid) {
        return build(maid, true);
    }

    private static MaidResponse build(Maid maid, boolean owner) {
        Map<Skill, BigDecimal> rates = new EnumMap<>(Skill.class);
        maid.skills().forEach(skill -> rates.put(skill, maid.pricing().rateFor(skill)));
        String cityName = Cities.byId(maid.city()).map(City::name).orElse(maid.city());
        return new MaidResponse(maid.id(), maid.name(), maid.locality(), maid.city(), cityName, maid.skills(),
                maid.pricing().hourlyRate(), rates, maid.gender(), maid.rating(), maid.profile().reviewCount(),
                maid.profile().experienceYears(), maid.profile().languages(), maid.profile().bio(),
                maid.zone().getId(), maid.availability().stream().map(AvailabilityWindowDto::from).toList(),
                owner ? maid.profile().mobile() : null, owner ? maid.openToBoosts() : null);
    }
}
