package com.example.maidbooking.infrastructure.seed;

import com.example.maidbooking.application.AdminTeamService;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.admin.AdminRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Demo only (the dev profile, with {@code demo-data.seed}): one admin for each role but owner, so the portal can be
 * tried as each. The owner is the number in {@code auth.admin-mobiles}. Never replaces an admin already there.
 */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "demo-data.seed", havingValue = "true")
class DemoAdminsSeeder implements ApplicationRunner {

    /** Fictional numbers, listed in the README. */
    static final Map<String, AdminRole> DEMO_ADMINS = Map.of(
            "9000000081", AdminRole.OPERATIONS,
            "9000000082", AdminRole.FINANCE,
            "9000000083", AdminRole.SUPPORT);

    private static final Map<AdminRole, String> NAMES = Map.of(
            AdminRole.OPERATIONS, "Demo Operations",
            AdminRole.FINANCE, "Demo Finance",
            AdminRole.SUPPORT, "Demo Support");

    private static final Logger log = LoggerFactory.getLogger(DemoAdminsSeeder.class);

    private final AccountRepository accounts;
    private final AdminTeamService team;
    private final Clock clock;

    DemoAdminsSeeder(AccountRepository accounts, AdminTeamService team, Clock clock) {
        this.accounts = accounts;
        this.team = team;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        Instant now = clock.instant();
        DEMO_ADMINS.forEach((mobile, role) -> {
            if (accounts.findByRoleAndMobile(Role.ADMIN, mobile).isEmpty()) {
                accounts.save(Account.register(Role.ADMIN, mobile, null, now).withProfile(NAMES.get(role), null, now));
                log.info("Demo {} admin created for ******{}", role.label().toLowerCase(), mobile.substring(6));
            }
            team.ensureRole(mobile, role, now);
        });
    }
}
