package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.RatingRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ratings both ways, after a visit is done. A customer rates the visit (stars, tags, a comment), which moves the
 * professional's rating everywhere it is shown; the professional rates the household, which only admins see.
 * Each visit gets at most one of each, within {@link RelationshipPolicy#ratingDays()} of being done.
 */
public final class RatingService {

    /** One visit of a booking as the rating sheet shows it. {@code stars} is null until rated. */
    public record VisitView(String occurrenceId, Instant startAt, Instant completedAt, boolean canRate,
                            Instant rateBy, Integer stars, List<String> tags, String comment) {
    }

    /** A booking's visits and their ratings, with the tags a customer can pick. */
    public record BookingRatings(String bookingId, String maidId, String maidName, List<String> tagOptions,
                                 List<VisitView> visits) {
    }

    /** A visit done recently and not rated yet: the "Rate your visit" prompt. */
    public record Pending(String bookingId, String occurrenceId, String maidId, String maidName, String title,
                          Instant completedAt, Instant rateBy) {
    }

    /** What admins see about a household: the average from professionals and each rating. */
    public record HouseholdSummary(String customerId, Double average, int count, List<HouseholdLine> ratings) {
    }

    public record HouseholdLine(String bookingId, String maidId, String maidName, int stars, String note,
                                Instant createdAt) {
    }

    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final RatingRepository ratings;
    private final CatalogueService catalogue;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final Clock clock;
    private final RelationshipPolicy policy;

    public RatingService(BookingRepository bookings, MaidRepository maids, RatingRepository ratings,
                         CatalogueService catalogue, MaidLockManager locks,
                         AuditTrail audit, Clock clock, RelationshipPolicy policy) {
        this.bookings = bookings;
        this.maids = maids;
        this.ratings = ratings;
        this.catalogue = catalogue;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
        this.policy = policy;
    }

    // ---- Customers --------------------------------------------------------------------------------------------

    public BookingRatings forBooking(Principal me, String bookingId) {
        Booking booking = customersBooking(me, bookingId);
        Instant now = clock.instant();
        List<VisitView> visits = booking.occurrences().stream()
                .filter(o -> o.visitStatus() == VisitStatus.COMPLETED)
                .map(o -> {
                    Optional<VisitRating> rated = ratings.visitRating(o.id());
                    Instant rateBy = rateBy(o);
                    return new VisitView(o.id(), o.slot().start(), o.completedAt(),
                            rated.isEmpty() && now.isBefore(rateBy), rateBy,
                            rated.map(VisitRating::stars).orElse(null),
                            rated.map(VisitRating::tags).orElse(List.of()),
                            rated.map(VisitRating::comment).orElse(null));
                })
                .toList();
        return new BookingRatings(booking.id(), booking.maidId(), maidName(booking.maidId()), policy.ratingTags(),
                visits);
    }

    /** Visits the customer can still rate, most recently done first. */
    public List<Pending> pending(Principal me) {
        requireRole(me, Role.CUSTOMER);
        Instant now = clock.instant();
        return bookings.findAll().stream()
                .filter(b -> b.customerId().equals(me.accountId()))
                .flatMap(b -> b.occurrences().stream()
                        .filter(o -> o.visitStatus() == VisitStatus.COMPLETED && o.completedAt() != null)
                        .filter(o -> now.isBefore(rateBy(o)))
                        .filter(o -> ratings.visitRating(o.id()).isEmpty())
                        .map(o -> new Pending(b.id(), o.id(), b.maidId(), maidName(b.maidId()), title(b),
                                o.completedAt(), rateBy(o))))
                .sorted(Comparator.comparing(Pending::completedAt).reversed())
                .toList();
    }

    /**
     * Rates a visit the customer had. 409 VISIT_NOT_COMPLETED, RATING_CLOSED or ALREADY_RATED; 400 for stars,
     * tags or a comment that can't be taken.
     */
    public VisitRating rate(Principal me, String bookingId, String occurrenceId, int stars, List<String> tags,
                            String comment) {
        Booking booking = customersBooking(me, bookingId);
        BookingOccurrence visit = rateable(booking, occurrenceId);
        List<String> picked = tags == null ? List.of() : tags.stream().distinct().toList();
        if (!policy.ratingTags().containsAll(picked)) {
            throw ValidationException.field("tags", Words.say("rating.pickTagsFromList"));
        }
        VisitRating rating = new VisitRating(visit.id(), booking.id(), booking.customerId(), booking.maidId(), stars,
                picked, comment, clock.instant());
        boolean added = locks.withLock(booking.maidId(), () -> {
            if (!ratings.addVisitRating(rating)) {
                return false;
            }
            maids.findById(booking.maidId()).ifPresent(maid -> maids.save(maid.withNewRating(stars)));
            return true;
        });
        if (!added) {
            throw new ConflictException(Words.say("rating.youAlreadyRatedThis"), "ALREADY_RATED");
        }
        audit.record(me, "VISIT_RATED", "booking", booking.id(),
                Map.of("occurrenceId", visit.id(), "stars", String.valueOf(stars)));
        return rating;
    }

    // ---- Professionals ----------------------------------------------------------------------------------------

    /** The visits this professional has already rated the household for. */
    public List<String> ratedByMaid(Principal me, String maidId) {
        if (!me.is(Role.ADMIN)) {
            me.requireMaid(maidId);
        }
        return ratings.householdRatingsByMaid(maidId).stream().map(HouseholdRating::occurrenceId).toList();
    }

    /** The professional rates the household after a visit they did. Same refusals as the customer's rating. */
    public HouseholdRating rateHousehold(Principal me, String bookingId, String occurrenceId, int stars, String note) {
        requireRole(me, Role.PARTNER);
        Booking booking = bookings.findById(bookingId)
                .orElseThrow(() -> new NotFoundException("Booking", bookingId));
        if (!booking.maidId().equals(me.maidId())) {
            throw new ForbiddenException(Words.say("rating.thisBookingIsnYours"), "NOT_YOURS");
        }
        BookingOccurrence visit = rateable(booking, occurrenceId);
        HouseholdRating rating = new HouseholdRating(visit.id(), booking.id(), booking.maidId(), booking.customerId(),
                stars, note, clock.instant());
        if (!ratings.addHouseholdRating(rating)) {
            throw new ConflictException("You've already rated this household for that visit", "ALREADY_RATED");
        }
        audit.record(me, "HOUSEHOLD_RATED", "booking", booking.id(),
                Map.of("occurrenceId", visit.id(), "stars", String.valueOf(stars)));
        return rating;
    }

    // ---- Admins -----------------------------------------------------------------------------------------------

    public HouseholdSummary household(Principal admin, String customerId) {
        requireRole(admin, Role.ADMIN);
        List<HouseholdRating> list = ratings.householdRatingsOf(customerId);
        Double average = list.isEmpty() ? null
                : Math.round(list.stream().mapToInt(HouseholdRating::stars).average().orElse(0) * 10) / 10.0;
        return new HouseholdSummary(customerId, average, list.size(), list.stream()
                .map(r -> new HouseholdLine(r.bookingId(), r.maidId(), maidName(r.maidId()), r.stars(), r.note(),
                        r.createdAt()))
                .toList());
    }

    // ---- Helpers ----------------------------------------------------------------------------------------------

    private Instant rateBy(BookingOccurrence visit) {
        Instant done = visit.completedAt() == null ? visit.slot().end() : visit.completedAt();
        return done.plus(policy.ratingWindow());
    }

    private BookingOccurrence rateable(Booking booking, String occurrenceId) {
        BookingOccurrence visit = booking.occurrence(occurrenceId);
        if (visit.visitStatus() != VisitStatus.COMPLETED) {
            throw new ConflictException(Words.say("rating.youCanRateVisit"), "VISIT_NOT_COMPLETED");
        }
        if (!clock.instant().isBefore(rateBy(visit))) {
            throw new ConflictException(Words.say("rating.closed", "days", policy.ratingDays()),
                    "RATING_CLOSED");
        }
        return visit;
    }

    private Booking customersBooking(Principal me, String bookingId) {
        requireRole(me, Role.CUSTOMER);
        Booking booking = bookings.findById(bookingId)
                .orElseThrow(() -> new NotFoundException("Booking", bookingId));
        if (!booking.customerId().equals(me.accountId())) {
            throw new ForbiddenException(Words.say("rating.thisBookingIsnYours"), "NOT_YOURS");
        }
        return booking;
    }

    private String title(Booking booking) {
        List<BookingTask> tasks = catalogue.tasksOf(booking);
        return tasks.size() > 1
                ? Words.say("booking.display.title.more", "name", tasks.get(0).name(), "count", tasks.size() - 1)
                : tasks.get(0).name();
    }

    private String maidName(String maidId) {
        return maids.findById(maidId).map(Maid::name).orElse(Words.say("rating.yourProfessional"));
    }

    private static void requireRole(Principal me, Role role) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(role);
    }
}
