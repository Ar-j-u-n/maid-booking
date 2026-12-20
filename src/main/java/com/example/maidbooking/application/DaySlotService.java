package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.discovery.DaySearchCriteria;
import com.example.maidbooking.domain.discovery.MaidFilterStrategy;
import com.example.maidbooking.domain.discovery.MaidSearchCriteria;
import com.example.maidbooking.domain.discovery.VisitSlots;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.discovery.TimeOfDay;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.rules.Surcharge;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * The customer app's view of the calendar: visits on the grid the rules in force set (see {@link VisitSlots}
 * and {@link com.example.maidbooking.domain.rules.SlotRules}), one hour long unless a length is asked for.
 * Answers "which slots does this professional have open on this date?" and "who can come on this date?". The price is the
 * maid's rate for the service for that length; a slot in a busy window carries its surcharge.
 */
public final class DaySlotService {

    private static final Duration VISIT_LENGTH = VisitSlots.VISIT_LENGTH;

    private final MaidRepository maids;
    private final AvailabilityService availability;
    private final MaidFilterStrategy filter;
    private final RuleBook rules;
    private final Clock clock;
    private final ZoneId marketZone;

    /** @param marketZone where "today" is read for a search across maids (each professional's slots use their own zone) */
    public DaySlotService(MaidRepository maids, AvailabilityService availability,
                          Collection<? extends MaidFilterStrategy> filters, RuleBook rules, Clock clock,
                          ZoneId marketZone) {
        this.maids = maids;
        this.availability = availability;
        this.filter = MaidFilterStrategy.allOf(filters);
        this.rules = rules;
        this.clock = clock;
        this.marketZone = marketZone;
    }

    /** The maid's open one-hour visits on {@code date} for {@code service}. */
    public DaySlots openSlots(String maidId, Skill service, LocalDate date) {
        return openSlots(maidId, service, date, null);
    }

    /** @param durationMinutes the visit length; null for an hour */
    public DaySlots openSlots(String maidId, Skill service, LocalDate date, Integer durationMinutes) {
        Maid maid = maids.findById(maidId).filter(Maid::isListed)
                .orElseThrow(() -> new NotFoundException("Maid", maidId));
        if (service == null) {
            throw new ValidationException("service is required");
        }
        if (!maid.offers(service)) {
            throw new ValidationException(maid.name() + " does not offer " + service);
        }
        Instant now = clock.instant();
        RuleSet current = rules.current();
        Duration length = length(current, durationMinutes);
        VisitSlots grid = VisitSlots.from(current.slots());
        grid.checkDate(date, now, maid.zone());
        return new DaySlots(maid, service, date, visitPrice(maid, service, length),
                open(grid, maid, date, now, null, length), current);
    }

    /**
     * Professionals in the city (or, without a city, exactly the area) who offer the service, pass the rating
     * and price filters and have at least one open visit on the date (in the time-of-day band, if given). In a
     * city-wide search, those from the area asked for come first; then earliest open visit, best rated,
     * cheapest, and by name.
     */
    public List<DayMatch> search(DaySearchCriteria criteria) {
        Instant now = clock.instant();
        RuleSet current = rules.current();
        VisitSlots grid = VisitSlots.from(current.slots());
        grid.checkDate(criteria.date(), now, marketZone);
        if (criteria.minRating() != null && (criteria.minRating() < 0 || criteria.minRating() > 5)) {
            throw new ValidationException("minRating must be between 0 and 5");
        }
        // The attribute filters (locality, service, rating, price) only look at the maid, not the window.
        MaidSearchCriteria attributes = new MaidSearchCriteria(criteria.locality(), criteria.service(),
                VisitSlots.day(criteria.date(), marketZone), criteria.minRating(), criteria.maxPrice(), null, null,
                criteria.city());
        return maids.findAll().stream()
                .filter(Maid::isListed)
                .filter(maid -> filter.matches(maid, attributes))
                .map(maid -> {
                    List<TimeSlot> open = open(grid, maid, criteria.date(), now, criteria.timeOfDay(), VISIT_LENGTH);
                    return open.isEmpty() ? null
                            : new DayMatch(maid, visitPrice(maid, criteria.service(), VISIT_LENGTH), open.get(0),
                                    open.size());
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing((DayMatch m) -> !attributes.prefers(m.maid()))
                        .thenComparing((DayMatch m) -> m.earliestSlot().start())
                        .thenComparing(Comparator.comparingDouble((DayMatch m) -> m.maid().rating()).reversed())
                        .thenComparing(DayMatch::price)
                        .thenComparing(m -> m.maid().name()))
                .toList();
    }

    private List<TimeSlot> open(VisitSlots grid, Maid maid, LocalDate date, Instant now, TimeOfDay band,
                                Duration length) {
        List<TimeSlot> busy = availability.busySlots(maid, VisitSlots.day(date, maid.zone()));
        return grid.open(maid, date, now, busy, band, length);
    }

    private static Duration length(RuleSet rules, Integer durationMinutes) {
        if (durationMinutes == null) {
            return VISIT_LENGTH;
        }
        Duration length = Duration.ofMinutes(durationMinutes);
        rules.pricing().checkDuration(length);
        return length;
    }

    private static BigDecimal visitPrice(Maid maid, Skill service, Duration length) {
        return maid.quote(service, TimeSlot.starting(Instant.EPOCH, length));
    }

    /** @param rules the version the prices and surcharges come from */
    public record DaySlots(Maid maid, Skill service, LocalDate date, BigDecimal price, List<TimeSlot> slots,
                           RuleSet rules) {

        /** The busy-time surcharge for this slot, if it has one. */
        public Optional<Surcharge> surcharge(TimeSlot slot) {
            return rules.pricing().surchargeFor(slot.start(), maid.zone());
        }
    }

    public record DayMatch(Maid maid, BigDecimal price, TimeSlot earliestSlot, int matchingSlots) {
    }
}
