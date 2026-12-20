package com.example.maidbooking.infrastructure.auth;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates an admin account for each number in {@code auth.admin-mobiles} that doesn't have one yet. */
@Component
class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final AccountRepository accounts;
    private final Clock clock;
    private final List<String> mobiles;

    AdminSeeder(AccountRepository accounts, Clock clock, @Value("${auth.admin-mobiles:}") List<String> mobiles) {
        this.accounts = accounts;
        this.clock = clock;
        this.mobiles = mobiles;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String mobile : mobiles) {
            if (mobile.isBlank() || accounts.findByRoleAndMobile(Role.ADMIN, mobile.trim()).isPresent()) {
                continue;
            }
            accounts.save(Account.register(Role.ADMIN, mobile.trim(), null, clock.instant()));
            log.info("Admin account created for ******{}", mobile.trim().substring(6));
        }
    }
}
