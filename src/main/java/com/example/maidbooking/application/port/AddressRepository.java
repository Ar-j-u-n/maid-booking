package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.location.Address;
import java.util.List;
import java.util.Optional;

/** Customers' saved addresses. */
public interface AddressRepository {

    Address save(Address address);

    Optional<Address> findById(String id);

    /** Oldest first. */
    List<Address> findByAccountId(String accountId);

    void delete(String id);

    /** Removes every address of the account (account deletion). */
    void deleteByAccountId(String accountId);
}
