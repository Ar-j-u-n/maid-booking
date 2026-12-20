package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.RatingRepository;
import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryRatingRepository implements RatingRepository {

    private final ConcurrentHashMap<String, VisitRating> visits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, HouseholdRating> households = new ConcurrentHashMap<>();

    @Override
    public boolean addVisitRating(VisitRating rating) {
        return visits.putIfAbsent(rating.occurrenceId(), rating) == null;
    }

    @Override
    public Optional<VisitRating> visitRating(String occurrenceId) {
        return Optional.ofNullable(visits.get(occurrenceId));
    }

    @Override
    public List<VisitRating> visitRatingsByCustomer(String customerId) {
        return visits.values().stream().filter(r -> r.customerId().equals(customerId))
                .sorted(Comparator.comparing(VisitRating::createdAt).reversed()).toList();
    }

    @Override
    public boolean addHouseholdRating(HouseholdRating rating) {
        return households.putIfAbsent(rating.occurrenceId(), rating) == null;
    }

    @Override
    public List<HouseholdRating> householdRatingsByMaid(String maidId) {
        return households.values().stream().filter(r -> r.maidId().equals(maidId))
                .sorted(Comparator.comparing(HouseholdRating::createdAt).reversed()).toList();
    }

    @Override
    public List<HouseholdRating> householdRatingsOf(String customerId) {
        return households.values().stream().filter(r -> r.customerId().equals(customerId))
                .sorted(Comparator.comparing(HouseholdRating::createdAt).reversed()).toList();
    }
}
