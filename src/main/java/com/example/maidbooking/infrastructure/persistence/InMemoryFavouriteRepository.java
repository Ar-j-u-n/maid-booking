package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.FavouriteRepository;
import com.example.maidbooking.domain.relationship.Favourite;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryFavouriteRepository implements FavouriteRepository {

    private final ConcurrentHashMap<String, Favourite> favourites = new ConcurrentHashMap<>();

    private static String key(String customerId, String maidId) {
        return customerId + "|" + maidId;
    }

    @Override
    public void add(Favourite favourite) {
        favourites.putIfAbsent(key(favourite.customerId(), favourite.maidId()), favourite);
    }

    @Override
    public void remove(String customerId, String maidId) {
        favourites.remove(key(customerId, maidId));
    }

    @Override
    public List<Favourite> findByCustomer(String customerId) {
        return favourites.values().stream().filter(f -> f.customerId().equals(customerId))
                .sorted(Comparator.comparing(Favourite::addedAt).reversed()).toList();
    }
}
