package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.AdminMemberRepository;
import com.example.maidbooking.domain.admin.AdminMember;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryAdminMemberRepository implements AdminMemberRepository {

    private final Map<String, AdminMember> byAccount = new ConcurrentHashMap<>();

    @Override
    public Optional<AdminMember> findByAccount(String accountId) {
        return Optional.ofNullable(byAccount.get(accountId));
    }

    @Override
    public List<AdminMember> findAll() {
        return byAccount.values().stream().sorted(Comparator.comparing(AdminMember::setAt)).toList();
    }

    @Override
    public AdminMember save(AdminMember member) {
        byAccount.put(member.accountId(), member);
        return member;
    }

    @Override
    public void delete(String accountId) {
        byAccount.remove(accountId);
    }
}
