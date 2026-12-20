package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * "Who can come on this date?" Where (a city, or an area alone, as in {@link MaidSearchCriteria}), service and
 * date are required; time of day, minimum rating and maximum price (the rate for this service, per visit hour)
 * are optional filters.
 */
public record DaySearchCriteria(
        String locality,
        Skill service,
        LocalDate date,
        TimeOfDay timeOfDay,
        Double minRating,
        BigDecimal maxPrice,
        String city) {

    public DaySearchCriteria {
        city = city == null || city.isBlank() ? null : Cities.require(city, "city").id();
        locality = locality == null || locality.isBlank() ? null : locality.trim();
        if (city == null && locality == null) {
            throw new ValidationException("locality is required");
        }
        if (service == null) {
            throw new ValidationException("service is required");
        }
        if (date == null) {
            throw new ValidationException("date is required");
        }
    }

    /** A search by area alone (no city): exactly that area. */
    public DaySearchCriteria(String locality, Skill service, LocalDate date, TimeOfDay timeOfDay, Double minRating,
                             BigDecimal maxPrice) {
        this(locality, service, date, timeOfDay, minRating, maxPrice, null);
    }
}
