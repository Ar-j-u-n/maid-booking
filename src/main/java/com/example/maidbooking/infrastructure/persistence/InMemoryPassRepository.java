package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.PassRepository;
import com.example.maidbooking.domain.promo.Pass;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryPassRepository implements PassRepository {

    private final ConcurrentHashMap<String, Pass> passes = new ConcurrentHashMap<>();

    @Override
    public List<Pass> findByCustomer(String customerId) {
        return passes.values().stream().filter(p -> p.customerId().equals(customerId))
                .sorted(Comparator.comparing(Pass::purchasedAt).reversed()).toList();
    }

    @Override
    public Pass save(Pass pass) {
        passes.put(pass.id(), pass);
        return pass;
    }
}
