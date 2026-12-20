package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.CatalogueRepository;
import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryCatalogueRepository implements CatalogueRepository {

    private final ConcurrentHashMap<Integer, CatalogueVersion> versions = new ConcurrentHashMap<>();

    @Override
    public Optional<CatalogueVersion> latest() {
        return versions.values().stream().max(Comparator.comparingInt(CatalogueVersion::version));
    }

    @Override
    public List<CatalogueVersion> findAll() {
        return versions.values().stream().sorted(Comparator.comparingInt(CatalogueVersion::version).reversed()).toList();
    }

    @Override
    public boolean insert(CatalogueVersion version) {
        return versions.putIfAbsent(version.version(), version) == null;
    }
}
