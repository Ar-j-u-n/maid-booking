package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import java.util.List;
import java.util.Optional;

/** Customers' ratings of visits and professionals' ratings of households, one of each per visit. */
public interface RatingRepository {

    /** Saves it unless the visit already has one; false if it had. */
    boolean addVisitRating(VisitRating rating);

    Optional<VisitRating> visitRating(String occurrenceId);

    List<VisitRating> visitRatingsByCustomer(String customerId);

    /** Saves it unless the visit already has one; false if it had. */
    boolean addHouseholdRating(HouseholdRating rating);

    /** The household ratings a professional gave, newest first. */
    List<HouseholdRating> householdRatingsByMaid(String maidId);

    /** The ratings a customer's household got, newest first. */
    List<HouseholdRating> householdRatingsOf(String customerId);
}
