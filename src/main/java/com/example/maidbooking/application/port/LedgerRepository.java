package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.util.List;
import java.util.Optional;

/** Balance entries. Append-only: entries are never changed or removed. */
public interface LedgerRepository {

    /** Every entry of the account, in any order. */
    List<LedgerEntry> findByAccount(String accountId);

    Optional<LedgerEntry> findByReference(String accountId, String reference);

    /**
     * Saves all the entries or none: false (and nothing saved) when any of their references is already used for
     * its account, so an event recorded once can't be recorded again.
     */
    boolean append(List<LedgerEntry> entries);
}
