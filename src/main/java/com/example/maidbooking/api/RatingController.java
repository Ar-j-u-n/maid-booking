package com.example.maidbooking.api;

import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.RatingService;
import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ratings after a visit: the customer rates the visit (and with it the professional), the professional rates the
 * household, and admins read the households' ratings. 409 VISIT_NOT_COMPLETED, RATING_CLOSED or ALREADY_RATED.
 */
@RestController
public class RatingController {

    public record RateVisitRequest(Integer stars, List<String> tags, String comment) {
    }

    public record RateHouseholdRequest(Integer stars, String note) {
    }

    public record VisitRatingResponse(String bookingId, String occurrenceId, int stars, List<String> tags,
                                      String comment, Instant createdAt) {
        static VisitRatingResponse of(VisitRating r) {
            return new VisitRatingResponse(r.bookingId(), r.occurrenceId(), r.stars(), r.tags(), r.comment(),
                    r.createdAt());
        }
    }

    public record HouseholdRatingResponse(String bookingId, String occurrenceId, int stars, String note,
                                          Instant createdAt) {
        static HouseholdRatingResponse of(HouseholdRating r) {
            return new HouseholdRatingResponse(r.bookingId(), r.occurrenceId(), r.stars(), r.note(), r.createdAt());
        }
    }

    private final RatingService ratings;

    public RatingController(RatingService ratings) {
        this.ratings = ratings;
    }

    /** The booking's done visits, each with its rating or whether it can still be rated, and the tags to pick. */
    @Access(Access.Level.CUSTOMER)
    @GetMapping("/api/v1/bookings/{bookingId}/rating")
    public RatingService.BookingRatings booking(@PathVariable String bookingId,
                                                @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                Principal me) {
        return ratings.forBooking(me, bookingId);
    }

    /** Visits done recently and not rated yet, most recent first: the "Rate your visit" prompt. */
    @Access(Access.Level.CUSTOMER)
    @GetMapping("/api/v1/me/ratings/pending")
    public List<RatingService.Pending> pending(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        return ratings.pending(me);
    }

    @Access(Access.Level.CUSTOMER)
    @PostMapping("/api/v1/bookings/{bookingId}/occurrences/{occurrenceId}/rating")
    @ResponseStatus(HttpStatus.CREATED)
    public VisitRatingResponse rate(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                    @RequestBody RateVisitRequest request,
                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                    Principal me) {
        return VisitRatingResponse.of(ratings.rate(me, bookingId, occurrenceId,
                request.stars() == null ? 0 : request.stars(), request.tags(), request.comment()));
    }

    /** The visits this professional has rated the household for, so the app doesn't ask again. */
    @Access(Access.Level.PARTNER)
    @GetMapping("/api/v1/partners/{maidId}/household-ratings")
    public List<String> rated(@PathVariable String maidId,
                              @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return ratings.ratedByMaid(me, maidId);
    }

    @Access(Access.Level.PARTNER)
    @PostMapping("/api/v1/bookings/{bookingId}/occurrences/{occurrenceId}/household-rating")
    @ResponseStatus(HttpStatus.CREATED)
    public HouseholdRatingResponse rateHousehold(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                                 @RequestBody RateHouseholdRequest request,
                                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL,
                                                         required = false) Principal me) {
        return HouseholdRatingResponse.of(ratings.rateHousehold(me, bookingId, occurrenceId,
                request.stars() == null ? 0 : request.stars(), request.note()));
    }

    @Access(Access.Level.ADMIN)
    @GetMapping("/api/v1/admin/customers/{accountId}/household-ratings")
    public RatingService.HouseholdSummary household(@PathVariable String accountId,
                                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL,
                                                            required = false) Principal me) {
        return ratings.household(me, accountId);
    }
}
