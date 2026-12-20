package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.domain.location.Address;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class InMemoryAddressRepository implements AddressRepository {

    private final Map<String, Address> byId = new LinkedHashMap<>();

    @Override
    public synchronized Address save(Address address) {
        byId.put(address.id(), address);
        return address;
    }

    @Override
    public synchronized Optional<Address> findById(String id) {
        return Optional.ofNullable(id == null ? null : byId.get(id));
    }

    @Override
    public synchronized List<Address> findByAccountId(String accountId) {
        return byId.values().stream().filter(a -> a.accountId().equals(accountId))
                .sorted(Comparator.comparing(Address::createdAt)).toList();
    }

    @Override
    public synchronized void delete(String id) {
        byId.remove(id);
    }

    @Override
    public synchronized void deleteByAccountId(String accountId) {
        byId.values().removeIf(a -> a.accountId().equals(accountId));
    }
}
