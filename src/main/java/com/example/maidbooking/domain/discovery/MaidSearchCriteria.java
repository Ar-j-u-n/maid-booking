package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.Set;

/**
 * What a customer searches for: where, a service and a window; the rest are optional filters ({@code null} or
 * empty means "any").
 *
 * <p>Where: with a {@code city} (a catalogue id), everyone in that city, and {@code locality} (optional) only
 * puts that area's professionals first. Without a city, {@code locality} is required and only professionals in
 * exactly that area are found.
 */
public record MaidSearchCriteria(
        String locality,
        Skill service,
        TimeSlot window,
        Double minRating,
        BigDecimal maxHourlyRate,
        Set<Skill> requiredSkills,
        Gender genderPreference,
        String city) {

    public MaidSearchCriteria {
        city = city == null || city.isBlank() ? null : Cities.require(city, "city").id();
        locality = locality == null || locality.isBlank() ? null : locality.trim();
        if (city == null && locality == null) {
            throw new ValidationException("locality is required");
        }
        if (service == null) {
            throw new ValidationException("service is required");
        }
        if (window == null) {
            throw new ValidationException("a start and end for the requested window are required");
        }
        if (minRating != null && (minRating < 0 || minRating > 5)) {
            throw new ValidationException("minRating must be between 0 and 5");
        }
        if (maxHourlyRate != null && maxHourlyRate.signum() <= 0) {
            throw new ValidationException("maxPrice must be positive");
        }
        requiredSkills = requiredSkills == null ? Set.of() : Set.copyOf(requiredSkills);
    }

    /** A search by area alone (no city): exactly that area. */
    public MaidSearchCriteria(String locality, Skill service, TimeSlot window, Double minRating,
                              BigDecimal maxHourlyRate, Set<Skill> requiredSkills, Gender genderPreference) {
        this(locality, service, window, minRating, maxHourlyRate, requiredSkills, genderPreference, null);
    }

    public static MaidSearchCriteria of(String locality, Skill service, TimeSlot window) {
        return new MaidSearchCriteria(locality, service, window, null, null, Set.of(), null);
    }

    /** True when this professional works where the search asks (the whole city, or exactly the area). */
    public boolean coversPlaceOf(Maid maid) {
        return city != null ? maid.isIn(city) : maid.servesLocality(locality);
    }

    /** True when a city-wide search should put this professional first: they work from the area asked for. */
    public boolean prefers(Maid maid) {
        return city != null && locality != null && maid.servesLocality(locality);
    }

    public MaidSearchCriteria withMinRating(Double value) {
        return new MaidSearchCriteria(locality, service, window, value, maxHourlyRate, requiredSkills, genderPreference,
                city);
    }

    public MaidSearchCriteria withMaxHourlyRate(BigDecimal value) {
        return new MaidSearchCriteria(locality, service, window, minRating, value, requiredSkills, genderPreference,
                city);
    }

    public MaidSearchCriteria withRequiredSkills(Set<Skill> value) {
        return new MaidSearchCriteria(locality, service, window, minRating, maxHourlyRate, value, genderPreference,
                city);
    }

    public MaidSearchCriteria withGenderPreference(Gender value) {
        return new MaidSearchCriteria(locality, service, window, minRating, maxHourlyRate, requiredSkills, value,
                city);
    }

    public MaidSearchCriteria withCity(String value) {
        return new MaidSearchCriteria(locality, service, window, minRating, maxHourlyRate, requiredSkills,
                genderPreference, value);
    }
}
