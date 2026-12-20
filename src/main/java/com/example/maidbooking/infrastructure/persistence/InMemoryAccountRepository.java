package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.Role;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryAccountRepository implements AccountRepository {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    @Override
    public Account save(Account account) {
        accounts.put(account.id(), account);
        return account;
    }

    @Override
    public Optional<Account> findById(String id) {
        return Optional.ofNullable(id == null ? null : accounts.get(id));
    }

    @Override
    public Optional<Account> findByRoleAndMobile(Role role, String mobile) {
        return accounts.values().stream()
                .filter(a -> a.role() == role && a.status() != AccountStatus.DELETED && mobile.equals(a.mobile()))
                .findFirst();
    }

    @Override
    public Optional<Account> findByMaidId(String maidId) {
        return accounts.values().stream().filter(a -> maidId.equals(a.maidId())).findFirst();
    }

    @Override
    public List<Account> findAll(Role role) {
        return accounts.values().stream()
                .filter(a -> role == null || a.role() == role)
                .sorted(Comparator.comparing(Account::createdAt).reversed().thenComparing(Account::id))
                .toList();
    }
}
