package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.change.Reschedule;
import com.example.maidbooking.domain.change.VisitProgress;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** {@link BookingChangeStore} in the process: gone on restart. */
public final class InMemoryBookingChangeStore implements BookingChangeStore {

    private final Map<String, VisitProgress> progress = new ConcurrentHashMap<>();
    private final Map<String, Extension> extensions = new ConcurrentHashMap<>();
    private final Map<String, Reschedule> reschedules = new ConcurrentHashMap<>();
    private final Map<String, Recovery> recoveries = new ConcurrentHashMap<>();

    @Override
    public VisitProgress save(VisitProgress value) {
        progress.put(value.occurrenceId(), value);
        return value;
    }

    @Override
    public Optional<VisitProgress> progress(String occurrenceId) {
        return Optional.ofNullable(progress.get(occurrenceId));
    }

    @Override
    public List<VisitProgress> progressOf(String bookingId) {
        return progress.values().stream().filter(p -> p.bookingId().equals(bookingId)).toList();
    }

    @Override
    public Extension save(Extension value) {
        extensions.put(value.id(), value);
        return value;
    }

    @Override
    public Optional<Extension> extension(String id) {
        return Optional.ofNullable(extensions.get(id));
    }

    @Override
    public List<Extension> extensionsOf(String bookingId) {
        return extensions.values().stream().filter(e -> e.bookingId().equals(bookingId))
                .sorted(Comparator.comparing(Extension::requestedAt)).toList();
    }

    @Override
    public List<Extension> pendingExtensions() {
        return extensions.values().stream().filter(Extension::isPending)
                .sorted(Comparator.comparing(Extension::requestedAt)).toList();
    }

    @Override
    public Reschedule save(Reschedule value) {
        reschedules.put(value.id(), value);
        return value;
    }

    @Override
    public List<Reschedule> reschedulesOf(String bookingId) {
        return reschedules.values().stream().filter(r -> r.bookingId().equals(bookingId))
                .sorted(Comparator.comparing(Reschedule::at)).toList();
    }

    @Override
    public Recovery save(Recovery value) {
        recoveries.put(value.id(), value);
        return value;
    }

    @Override
    public Optional<Recovery> recovery(String id) {
        return Optional.ofNullable(recoveries.get(id));
    }

    @Override
    public List<Recovery> recoveriesOf(String bookingId) {
        return recoveries.values().stream().filter(r -> r.bookingId().equals(bookingId))
                .sorted(Comparator.comparing(Recovery::createdAt)).toList();
    }

    @Override
    public List<Recovery> openRecoveries() {
        return recoveries.values().stream().filter(Recovery::isOpen)
                .sorted(Comparator.comparing(Recovery::createdAt)).toList();
    }
}
