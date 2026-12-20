package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import java.util.List;
import java.util.Optional;

public interface AccountRepository {

    Account save(Account account);

    Optional<Account> findById(String id);

    /** The account (not deleted) that signs in with this number for this role. */
    Optional<Account> findByRoleAndMobile(Role role, String mobile);

    Optional<Account> findByMaidId(String maidId);

    /** Every account with this role, or every account when role is null; newest first. */
    List<Account> findAll(Role role);
}
