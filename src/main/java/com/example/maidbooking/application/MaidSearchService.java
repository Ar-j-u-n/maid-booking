package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.discovery.MaidFilterStrategy;
import com.example.maidbooking.domain.discovery.MaidSearchCriteria;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Applies whatever filters it is given (cheap attribute checks first), then keeps only maids who are
 * actually free for the window. In a city-wide search, professionals from the area asked for come first; then
 * best rated, then cheapest. New filters plug in without changes here.
 */
public final class MaidSearchService {


    private final MaidRepository maids;
    private final AvailabilityService availability;
    private final MaidFilterStrategy filter;

    public MaidSearchService(MaidRepository maids, AvailabilityService availability,
                             Collection<? extends MaidFilterStrategy> filters) {
        this.maids = maids;
        this.availability = availability;
        this.filter = MaidFilterStrategy.allOf(filters);
    }

    public List<MaidMatch> search(MaidSearchCriteria criteria) {
        return maids.findAll().stream()
                .filter(Maid::isListed)
                .filter(maid -> filter.matches(maid, criteria))
                .filter(maid -> availability.isAvailable(maid, criteria.window()))
                .sorted(Comparator.comparing((Maid maid) -> !criteria.prefers(maid))
                        .thenComparing(ranking(criteria.service())))
                .map(maid -> new MaidMatch(maid, maid.quote(criteria.service(), criteria.window())))
                .toList();
    }

    /** Best rated first, then cheapest for this service, then by name. */
    static Comparator<Maid> ranking(Skill service) {
        return Comparator.comparingDouble(Maid::rating).reversed()
                .thenComparing(maid -> maid.pricing().rateFor(service))
                .thenComparing(Maid::name);
    }
}
