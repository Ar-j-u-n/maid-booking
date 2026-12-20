package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Joining as a professional from the partner app. A new number signs in, fills in an application (who they are,
 * which city and area, which services at what price, which hours) and waits for an admin's review. A rejected application can
 * be fixed and sent again. Approval itself is in {@link AdminService}.
 */
public final class PartnerOnboardingService {

    /** Where the signed-in partner is on the way to taking jobs. */
    public enum Stage {
        /** Signed up but not applied yet. */
        NOT_APPLIED,
        APPLIED,
        APPROVED,
        REJECTED,
        SUSPENDED
    }

    /**
     * What a professional sends to join. {@code city} is a catalogue id (null: Bengaluru) and {@code locality} the
     * area they work from. Services, prices and hours are a {@link WorkSchedule}.
     */
    public record Application(String name, Gender gender, String locality, int experienceYears,
                              List<String> languages, String bio, WorkSchedule schedule, String city) {

        public Application(String name, Gender gender, String locality, int experienceYears, List<String> languages,
                           String bio, WorkSchedule schedule) {
            this(name, gender, locality, experienceYears, languages, bio, schedule, null);
        }
    }

    /**
     * The partner app's first answer after sign-in.
     *
     * @param maid      null until they apply
     * @param note      why the application was turned down, or why the profile was suspended; null otherwise
     * @param appliedAt when the application (or the last change to it) was sent
     */
    public record Home(Account account, Maid maid, Stage stage, String note, Instant appliedAt) {
    }

    private final AccountRepository accounts;
    private final MaidRepository maids;
    private final MaidLockManager locks;
    private final AuditLog auditLog;
    private final AuditTrail audit;
    private final Clock clock;
    private final ZoneId zone;

    public PartnerOnboardingService(AccountRepository accounts, MaidRepository maids, MaidLockManager locks,
                                    AuditLog auditLog, AuditTrail audit, Clock clock, ZoneId zone) {
        this.accounts = accounts;
        this.maids = maids;
        this.locks = locks;
        this.auditLog = auditLog;
        this.audit = audit;
        this.clock = clock;
        this.zone = zone;
    }

    public Home home(Principal me) {
        Account account = partnerAccount(me);
        if (account.maidId() == null) {
            return new Home(account, null, Stage.NOT_APPLIED, null, null);
        }
        Maid maid = maids.findById(account.maidId()).orElseThrow(() -> new NotFoundException("Maid", account.maidId()));
        Stage stage = switch (maid.status()) {
            case APPLIED -> Stage.APPLIED;
            case APPROVED -> Stage.APPROVED;
            case REJECTED -> Stage.REJECTED;
            case SUSPENDED -> Stage.SUSPENDED;
            case DELETED -> throw new ForbiddenException("This profile was deleted", "PARTNER_DELETED");
        };
        List<AuditEntry> history = auditLog.recent(50, maid.id(), null);
        String note = switch (stage) {
            case REJECTED -> reason(history, "PARTNER_REJECTED");
            case SUSPENDED -> reason(history, "PARTNER_SUSPENDED");
            default -> null;
        };
        Instant appliedAt = history.stream().filter(e -> e.action().equals("PARTNER_APPLIED")).findFirst()
                .map(AuditEntry::at).orElse(null);
        return new Home(account, maid, stage, note, appliedAt);
    }

    /**
     * Sends an application, or a changed one while it waits or after it was turned down. An approved or
     * suspended professional can't apply again: their profile is edited from the Availability tab instead.
     */
    public Home apply(Principal me, Application application) {
        Account account = partnerAccount(me);
        check(application);
        String city = application.city() == null || application.city().isBlank() ? Cities.DEFAULT_ID
                : Cities.require(application.city(), "city").id();
        String locality = Areas.clean(maids, city, application.locality(), account.maidId());
        MaidProfile profile = new MaidProfile(application.bio(), application.languages(),
                application.experienceYears(), 0, account.mobile());
        Instant now = clock.instant();
        if (account.maidId() == null) {
            String maidId = "pro-" + UUID.randomUUID().toString().substring(0, 8);
            Maid draft = new Maid(maidId, application.name().trim(), locality, application.schedule().prices().keySet(),
                    new Pricing(BigDecimal.ONE),
                    application.gender(), 0, List.of(new AvailabilityWindow.Weekly(
                    application.schedule().days(), application.schedule().from(), application.schedule().to())),
                    zone, profile, PartnerStatus.APPLIED, city);
            locks.withLock(maidId, () -> maids.save(application.schedule().applyTo(draft)));
            accounts.save(account.withMaid(maidId, now));
            audit.record(me, "PARTNER_APPLIED", "maid", maidId, Map.of("city", city));
            return home(me);
        }
        String maidId = account.maidId();
        locks.withLock(maidId, () -> {
            Maid maid = maids.findById(maidId).orElseThrow(() -> new NotFoundException("Maid", maidId));
            if (maid.status() != PartnerStatus.APPLIED && maid.status() != PartnerStatus.REJECTED) {
                throw new ConflictException("You're already a professional with us: change your services and hours"
                        + " in Availability", "ALREADY_APPROVED");
            }
            Maid updated = new Maid(maid.id(), application.name().trim(), locality, maid.skills(), maid.pricing(),
                    application.gender(), maid.rating(), maid.availability(), maid.zone(), profile,
                    PartnerStatus.APPLIED, city, maid.openToBoosts());
            return maids.save(application.schedule().applyTo(updated));
        });
        audit.record(me, "PARTNER_APPLIED", "maid", maidId, Map.of("again", "true", "city", city));
        return home(me);
    }

    private Account partnerAccount(Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in to continue",
                    "SIGN_IN_REQUIRED");
        }
        me.require(Role.PARTNER);
        return accounts.findById(me.accountId()).orElseThrow(() -> new NotFoundException("Account", me.accountId()));
    }

    private static void check(Application application) {
        if (application.name() == null || application.name().trim().length() < 2 || application.name().trim().length() > 60
                || application.name().chars().anyMatch(Character::isDigit)) {
            throw new ValidationException("name: enter your full name, 2 to 60 letters");
        }
        if (application.gender() == null) {
            throw new ValidationException("gender is required");
        }
        if (application.experienceYears() < 0 || application.experienceYears() > 60) {
            throw new ValidationException("experienceYears must be between 0 and 60");
        }
        if (application.schedule() == null) {
            throw new ValidationException("days, from, to and services are required");
        }
    }

    private static String reason(List<AuditEntry> history, String action) {
        return history.stream().filter(e -> e.action().equals(action)).findFirst()
                .map(e -> e.detail() == null ? null : e.detail().get("reason")).orElse(null);
    }
}
