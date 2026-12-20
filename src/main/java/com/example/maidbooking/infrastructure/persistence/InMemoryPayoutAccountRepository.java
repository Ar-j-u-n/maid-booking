package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.domain.partner.PayoutAccount;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryPayoutAccountRepository implements PayoutAccountRepository {

    private final Map<String, PayoutAccount> byMaid = new ConcurrentHashMap<>();

    @Override
    public Optional<PayoutAccount> findByMaid(String maidId) {
        return Optional.ofNullable(byMaid.get(maidId));
    }

    @Override
    public PayoutAccount save(PayoutAccount account) {
        byMaid.put(account.maidId(), account);
        return account;
    }
}
