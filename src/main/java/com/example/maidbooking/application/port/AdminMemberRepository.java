package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.admin.AdminMember;
import java.util.List;
import java.util.Optional;

/** Admin roles, one per admin account. */
public interface AdminMemberRepository {

    Optional<AdminMember> findByAccount(String accountId);

    List<AdminMember> findAll();

    /** Adds or replaces the account's role. */
    AdminMember save(AdminMember member);

    void delete(String accountId);
}
