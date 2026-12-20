package com.example.maidbooking.application;

import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

/** A customer with visits left on a Pass that hasn't ended uses them, or waits for it to end, first. */
public final class PassDeletionGuard implements DeletionGuard {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final PromoService promos;
    private final ZoneId zone;

    public PassDeletionGuard(PromoService promos, ZoneId zone) {
        this.promos = promos;
        this.zone = zone;
    }

    @Override
    public Optional<AccountService.Blocker> check(Account account) {
        if (account.role() != Role.CUSTOMER) {
            return Optional.empty();
        }
        return promos.activePass(account.id()).map(active -> new AccountService.Blocker("PASS_VISITS_LEFT",
                Words.say("account.delete.blocker.pass",
                        "visits", Labels.plural(active.visitsLeft(), "Pass visit", "Pass visits"),
                        "day", DAY.format(active.pass().expiresAt().atZone(zone))), active.visitsLeft()));
    }
}
