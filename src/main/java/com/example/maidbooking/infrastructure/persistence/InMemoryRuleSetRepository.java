package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.RuleSetRepository;
import com.example.maidbooking.domain.rules.RuleSet;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryRuleSetRepository implements RuleSetRepository {

    private final ConcurrentHashMap<Integer, RuleSet> versions = new ConcurrentHashMap<>();

    @Override
    public List<RuleSet> findAll() {
        return versions.values().stream().sorted(Comparator.comparingInt(RuleSet::version)).toList();
    }

    @Override
    public Optional<RuleSet> findByVersion(int version) {
        return Optional.ofNullable(versions.get(version));
    }

    @Override
    public boolean insert(RuleSet rules) {
        return versions.putIfAbsent(rules.version(), rules) == null;
    }
}
