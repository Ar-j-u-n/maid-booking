package com.example.maidbooking.application;

import com.example.maidbooking.domain.account.Account;
import java.util.Optional;

/** Something else that has to be sorted out before an account can be deleted, e.g. money left in it. */
@FunctionalInterface
public interface DeletionGuard {

    Optional<AccountService.Blocker> check(Account account);
}
