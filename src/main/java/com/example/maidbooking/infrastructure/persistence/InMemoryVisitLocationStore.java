package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.VisitLocationStore;
import com.example.maidbooking.domain.change.VisitLocation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** {@link VisitLocationStore} in the process: gone on restart. */
public final class InMemoryVisitLocationStore implements VisitLocationStore {

    private final Map<String, VisitLocation> points = new ConcurrentHashMap<>();

    @Override
    public void save(VisitLocation location) {
        points.put(location.occurrenceId(), location);
    }

    @Override
    public Optional<VisitLocation> find(String occurrenceId) {
        return Optional.ofNullable(points.get(occurrenceId));
    }

    @Override
    public List<VisitLocation> ofBooking(String bookingId) {
        return points.values().stream().filter(p -> p.bookingId().equals(bookingId)).toList();
    }

    @Override
    public List<VisitLocation> all() {
        return List.copyOf(points.values());
    }

    @Override
    public void delete(String occurrenceId) {
        points.remove(occurrenceId);
    }
}
