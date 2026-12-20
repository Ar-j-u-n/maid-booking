package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AdminMemberRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.domain.admin.AdminMember;
import com.example.maidbooking.domain.admin.AdminRole;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who the admins are and what each may do. An admin's role is stored apart from their account
 * ({@link AdminMemberRepository}); an admin named in {@code auth.admin-mobiles} without a stored role is an
 * {@link AdminRole#OWNER}, so a fresh server always has someone who can add the others. There is always at least one
 * owner: the last can't be removed or given another role. Changes take effect on the admin's next request.
 */
public final class AdminTeamService {

    /** What an admin may do in each area: CHANGE (and read), READ, or not listed. */
    public enum Can { READ, CHANGE }

    /** The signed-in admin, for the portal: who they are and what it should show them. */
    public record Me(String accountId, String mobile, String name, AdminRole role, String roleLabel,
                     Map<AdminArea, Can> areas) {
    }

    /** One admin on the Admins page. {@code you} marks the one asking. */
    public record Member(String accountId, String mobile, String name, AdminRole role, String roleLabel,
                         Instant since, boolean you) {
    }

    /** A role and what it means, for the role picker. */
    public record RoleOption(AdminRole role, String label, String description) {
    }

    private final AccountRepository accounts;
    private final AdminMemberRepository members;
    private final AuthService auth;
    private final AuditTrail audit;
    private final Clock clock;
    private final Set<String> configuredOwners;

    public AdminTeamService(AccountRepository accounts, AdminMemberRepository members, AuthService auth,
                            AuditTrail audit, Clock clock, Set<String> configuredOwners) {
        this.accounts = accounts;
        this.members = members;
        this.auth = auth;
        this.audit = audit;
        this.clock = clock;
        this.configuredOwners = configuredOwners.stream().map(String::strip).filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The admin's role, or empty if the account isn't an active admin or has none. */
    public Optional<AdminRole> roleOf(String accountId) {
        return accounts.findById(accountId)
                .filter(a -> a.role() == Role.ADMIN && a.isActive())
                .flatMap(this::roleOf);
    }

    private Optional<AdminRole> roleOf(Account admin) {
        Optional<AdminRole> stored = members.findByAccount(admin.id()).map(AdminMember::role);
        if (stored.isPresent()) {
            return stored;
        }
        return configuredOwners.contains(admin.mobile()) ? Optional.of(AdminRole.OWNER) : Optional.empty();
    }

    /** The signed-in admin and, per area, what they can do. */
    public Me me(Principal me) {
        Account account = admin(me);
        AdminRole role = roleOf(account).orElseThrow(AdminTeamService::noRole);
        Map<AdminArea, Can> areas = new LinkedHashMap<>();
        for (AdminArea area : AdminArea.values()) {
            if (area.canChange(role)) {
                areas.put(area, Can.CHANGE);
            } else if (area.canRead(role)) {
                areas.put(area, Can.READ);
            }
        }
        return new Me(account.id(), account.mobile(), account.name(), role, role.label(), Map.copyOf(areas));
    }

    /** Every active admin, owners first, then by role and since when. */
    public List<Member> list(Principal me) {
        return activeAdmins().stream()
                .map(a -> member(a, me))
                .filter(m -> m.role() != null)
                .sorted(Comparator.comparing(Member::role).thenComparing(Member::since))
                .toList();
    }

    public List<RoleOption> roles() {
        return java.util.Arrays.stream(AdminRole.values())
                .map(r -> new RoleOption(r, r.label(), r.description())).toList();
    }

    /** Makes the number an admin with {@code role}. They sign in with a code like any admin. */
    public Member add(Principal me, String rawMobile, String name, AdminRole role) {
        requireRole(role);
        String mobile;
        try {
            mobile = MobileNumbers.normalize(rawMobile, "mobile");
        } catch (ValidationException e) {
            throw ValidationException.field("mobile", "Enter a 10-digit Indian mobile number");
        }
        if (accounts.findByRoleAndMobile(Role.ADMIN, mobile).isPresent()) {
            throw new ConflictException("+91 " + mobile + " is already an admin", "ALREADY_ADMIN");
        }
        Instant now = clock.instant();
        Account account = Account.register(Role.ADMIN, mobile, null, now);
        if (name != null && !name.isBlank()) {
            account = account.withProfile(name, null, now);
        }
        accounts.save(account);
        members.save(new AdminMember(account.id(), role, me.accountId(), now));
        audit.record(me, "ADMIN_ADDED", "account", account.id(), Map.of("role", role.name()));
        return member(account, me);
    }

    /** Gives an admin another role. The last owner keeps theirs. */
    public Member changeRole(Principal me, String accountId, AdminRole role) {
        requireRole(role);
        Account account = activeAdmin(accountId);
        AdminRole before = roleOf(account).orElse(null);
        if (before == role) {
            return member(account, me);
        }
        if (before == AdminRole.OWNER && owners() <= 1) {
            throw new ConflictException("Add another owner before changing the last owner's role", "LAST_OWNER");
        }
        members.save(new AdminMember(account.id(), role, me.accountId(), clock.instant()));
        audit.record(me, "ADMIN_ROLE_CHANGED", "account", account.id(),
                Map.of("from", before == null ? "none" : before.name(), "to", role.name()));
        return member(account, me);
    }

    /**
     * Takes an admin away: their account is closed (number, name and email removed) and signed out everywhere.
     * Nobody removes themselves, and the last owner stays.
     */
    public void remove(Principal me, String accountId) {
        Account account = activeAdmin(accountId);
        if (account.id().equals(me.accountId())) {
            throw new ConflictException("You can't remove yourself: ask another owner", "REMOVE_SELF");
        }
        if (roleOf(account).orElse(null) == AdminRole.OWNER && owners() <= 1) {
            throw new ConflictException("Add another owner before removing the last one", "LAST_OWNER");
        }
        Instant now = clock.instant();
        accounts.save(account.delete(now));
        members.delete(account.id());
        auth.signOutEverywhere(account.id());
        audit.record(me, "ADMIN_REMOVED", "account", account.id());
    }

    /** Gives the number's admin account {@code role} unless it already has one (startup seeding). */
    public void ensureRole(String mobile, AdminRole role, Instant now) {
        accounts.findByRoleAndMobile(Role.ADMIN, mobile)
                .filter(a -> members.findByAccount(a.id()).isEmpty())
                .ifPresent(a -> members.save(new AdminMember(a.id(), role, null, now)));
    }

    /** The account is the only owner left, so it can't go (see {@code AccountService#withLastAdminRule}). */
    public boolean isLastOwner(String accountId) {
        return roleOf(accountId).orElse(null) == AdminRole.OWNER && owners() <= 1;
    }

    private long owners() {
        return activeAdmins().stream().filter(a -> roleOf(a).orElse(null) == AdminRole.OWNER).count();
    }

    private List<Account> activeAdmins() {
        return accounts.findAll(Role.ADMIN).stream().filter(Account::isActive).toList();
    }

    private Member member(Account account, Principal me) {
        AdminRole role = roleOf(account).orElse(null);
        Instant since = members.findByAccount(account.id()).map(AdminMember::setAt).orElse(account.createdAt());
        return new Member(account.id(), account.mobile(), account.name(), role, role == null ? null : role.label(),
                since, me != null && account.id().equals(me.accountId()));
    }

    private Account admin(Principal me) {
        if (me == null) {
            throw new ForbiddenException("Sign in as an admin", "WRONG_ROLE");
        }
        me.require(Role.ADMIN);
        return accounts.findById(me.accountId()).orElseThrow(() -> new NotFoundException("Account", me.accountId()));
    }

    private Account activeAdmin(String accountId) {
        return accounts.findById(accountId)
                .filter(a -> a.role() == Role.ADMIN && a.isActive())
                .orElseThrow(() -> NotFoundException.withCode("No admin with that account", "NOT_FOUND"));
    }

    private static void requireRole(AdminRole role) {
        if (role == null) {
            throw ValidationException.field("role", "Choose a role");
        }
    }

    static ForbiddenException noRole() {
        return new ForbiddenException("Your admin account has no role yet: ask an owner to give you one",
                "NO_ADMIN_ROLE");
    }
}
