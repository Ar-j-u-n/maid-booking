package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class InMemoryLedgerRepository implements LedgerRepository {

    private final List<LedgerEntry> entries = new ArrayList<>();
    private final Set<String> references = new HashSet<>();

    @Override
    public synchronized List<LedgerEntry> findByAccount(String accountId) {
        return entries.stream().filter(e -> e.accountId().equals(accountId)).toList();
    }

    @Override
    public synchronized Optional<LedgerEntry> findByReference(String accountId, String reference) {
        return entries.stream().filter(e -> e.accountId().equals(accountId) && e.reference().equals(reference))
                .findFirst();
    }

    @Override
    public synchronized boolean append(List<LedgerEntry> moves) {
        Set<String> keys = new HashSet<>();
        for (LedgerEntry move : moves) {
            String key = move.accountId() + "|" + move.reference();
            if (references.contains(key) || !keys.add(key)) {
                return false;
            }
        }
        references.addAll(keys);
        entries.addAll(moves);
        return true;
    }
}
