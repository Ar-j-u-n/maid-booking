package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.relationship.Favourite;
import java.util.List;

/** Customers' favourite professionals. */
public interface FavouriteRepository {

    /** Adds it unless it is there already. */
    void add(Favourite favourite);

    void remove(String customerId, String maidId);

    /** The customer's favourites, newest first. */
    List<Favourite> findByCustomer(String customerId);
}
