package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.WaitlistRepository;
import com.example.maidbooking.domain.location.WaitlistEntry;
import java.util.ArrayList;
import java.util.List;

public final class InMemoryWaitlistRepository implements WaitlistRepository {

    private final List<WaitlistEntry> entries = new ArrayList<>();

    @Override
    public synchronized WaitlistEntry save(WaitlistEntry entry) {
        entries.add(entry);
        return entry;
    }

    @Override
    public synchronized List<WaitlistEntry> findAll() {
        return List.copyOf(entries);
    }
}
