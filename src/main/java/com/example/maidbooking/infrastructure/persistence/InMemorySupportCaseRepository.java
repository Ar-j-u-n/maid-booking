package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.domain.support.SupportCase;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public final class InMemorySupportCaseRepository implements SupportCaseRepository {

    private final Map<String, SupportCase> cases = new ConcurrentHashMap<>();

    @Override
    public SupportCase save(SupportCase supportCase) {
        cases.put(supportCase.id(), supportCase);
        return supportCase;
    }

    @Override
    public Optional<SupportCase> findById(String id) {
        return Optional.ofNullable(cases.get(id));
    }

    @Override
    public List<SupportCase> findByCustomer(String customerId) {
        return where(c -> c.customerId().equals(customerId));
    }

    @Override
    public List<SupportCase> findByBooking(String bookingId) {
        return where(c -> c.bookingId().equals(bookingId));
    }

    @Override
    public List<SupportCase> findAll() {
        return where(c -> true);
    }

    private List<SupportCase> where(Predicate<SupportCase> test) {
        return cases.values().stream().filter(test)
                .sorted(Comparator.comparing(SupportCase::openedAt).reversed().thenComparing(SupportCase::id))
                .toList();
    }
}
