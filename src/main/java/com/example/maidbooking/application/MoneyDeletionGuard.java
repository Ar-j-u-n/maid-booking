package com.example.maidbooking.application;

import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.wallet.Wallet;
import java.util.Optional;

/** A customer with Money left (cash, or a bonus that hasn't run out) uses it, or has it paid back, first. */
public final class MoneyDeletionGuard implements DeletionGuard {

    private final WalletLedger ledger;

    public MoneyDeletionGuard(WalletLedger ledger) {
        this.ledger = ledger;
    }

    @Override
    public Optional<AccountService.Blocker> check(Account account) {
        if (account.role() != Role.CUSTOMER) {
            return Optional.empty();
        }
        Wallet wallet = ledger.wallet(account.id());
        if (wallet.cash().signum() > 0) {
            return Optional.of(new AccountService.Blocker("MONEY_BALANCE", Words.say("account.delete.blocker.money",
                    "amount", Labels.rupees(wallet.cash())), 1));
        }
        if (wallet.bonus().signum() > 0) {
            return Optional.of(new AccountService.Blocker("MONEY_BALANCE", Words.say("account.delete.blocker.bonus",
                    "amount", Labels.rupees(wallet.bonus())), 1));
        }
        return Optional.empty();
    }
}
