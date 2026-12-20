package com.example.maidbooking.domain.discovery;

import com.example.maidbooking.domain.maid.Maid;
import java.util.Collection;
import java.util.List;

/**
 * One rule a maid must pass to show up in a search. Filters compose with {@link #and} / {@link #allOf},
 * so a new rule is a new implementation; the search service never changes.
 * A filter whose criterion is absent from the search must accept every maid.
 */
@FunctionalInterface
public interface MaidFilterStrategy {

    boolean matches(Maid maid, MaidSearchCriteria criteria);

    default MaidFilterStrategy and(MaidFilterStrategy other) {
        return (maid, criteria) -> matches(maid, criteria) && other.matches(maid, criteria);
    }

    static MaidFilterStrategy acceptAll() {
        return (maid, criteria) -> true;
    }

    static MaidFilterStrategy allOf(Collection<? extends MaidFilterStrategy> filters) {
        List<MaidFilterStrategy> copy = List.copyOf(filters);
        return (maid, criteria) -> copy.stream().allMatch(filter -> filter.matches(maid, criteria));
    }
}
