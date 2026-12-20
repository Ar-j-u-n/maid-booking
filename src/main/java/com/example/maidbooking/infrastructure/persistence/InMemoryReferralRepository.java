package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.ReferralRepository;
import com.example.maidbooking.domain.wallet.Referral;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class InMemoryReferralRepository implements ReferralRepository {

    private final Map<String, String> codes = new HashMap<>();
    private final Map<String, String> owners = new HashMap<>();
    private final Map<String, Referral> byReferee = new HashMap<>();

    @Override
    public synchronized Optional<String> codeOf(String accountId) {
        return Optional.ofNullable(codes.get(accountId));
    }

    @Override
    public synchronized Optional<String> ownerOfCode(String code) {
        return Optional.ofNullable(owners.get(code));
    }

    @Override
    public synchronized boolean saveCode(String accountId, String code) {
        if (codes.containsKey(accountId) || owners.containsKey(code)) {
            return false;
        }
        codes.put(accountId, code);
        owners.put(code, accountId);
        return true;
    }

    @Override
    public synchronized Optional<Referral> findByReferee(String refereeId) {
        return Optional.ofNullable(byReferee.get(refereeId));
    }

    @Override
    public synchronized List<Referral> findByReferrer(String referrerId) {
        return byReferee.values().stream().filter(r -> r.referrerId().equals(referrerId)).toList();
    }

    @Override
    public synchronized boolean insert(Referral referral) {
        return byReferee.putIfAbsent(referral.refereeId(), referral) == null;
    }

    @Override
    public synchronized void update(Referral referral) {
        byReferee.put(referral.refereeId(), referral);
    }
}
