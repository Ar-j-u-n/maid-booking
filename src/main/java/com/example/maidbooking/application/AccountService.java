package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The signed-in person's own account: profile, and deletion.
 *
 * <p>Deletion first checks what would be left hanging (paid visits still to come, a professional's earnings not
 * yet paid out). If nothing blocks it, it removes personal data, keeps the records that money and
 * bookings need (under the account id, without a name), and signs the account out everywhere.
 */
public final class AccountService {

    public static final String CONFIRM_WORD = "DELETE";

    public record Blocker(String code, String message, long count) {
    }

    public record DeletionCheck(boolean allowed, List<Blocker> blockers, List<String> removed, List<String> kept) {
    }

    private final AccountRepository accounts;
    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final MaidLockManager locks;
    private final AuthService auth;
    private final AuditTrail audit;
    private final Clock clock;
    private final PayoutService payouts;
    private final AddressRepository addresses;
    /** Whether deleting this admin account would leave no one who can manage the admins. */
    private java.util.function.Predicate<String> lastAdmin = this::onlyActiveAdmin;
    private final List<DeletionGuard> guards;

    public AccountService(AccountRepository accounts, BookingRepository bookings, MaidRepository maids,
                          MaidLockManager locks, AuthService auth, AuditTrail audit, Clock clock) {
        this(accounts, bookings, maids, locks, auth, audit, clock, null, null);
    }

    /** @param payouts for professionals: deletion waits until their earnings are paid out (null: not checked) */
    public AccountService(AccountRepository accounts, BookingRepository bookings, MaidRepository maids,
                          MaidLockManager locks, AuthService auth, AuditTrail audit, Clock clock,
                          PayoutService payouts) {
        this(accounts, bookings, maids, locks, auth, audit, clock, payouts, null);
    }

    /** @param addresses customers' saved addresses, removed when the account is deleted (null: none kept) */
    public AccountService(AccountRepository accounts, BookingRepository bookings, MaidRepository maids,
                          MaidLockManager locks, AuthService auth, AuditTrail audit, Clock clock,
                          PayoutService payouts, AddressRepository addresses) {
        this(accounts, bookings, maids, locks, auth, audit, clock, payouts, addresses, List.of());
    }

    /** @param guards anything else that must be sorted out first, such as Money or Pass visits left */
    public AccountService(AccountRepository accounts, BookingRepository bookings, MaidRepository maids,
                          MaidLockManager locks, AuthService auth, AuditTrail audit, Clock clock,
                          PayoutService payouts, AddressRepository addresses, List<DeletionGuard> guards) {
        this.guards = List.copyOf(guards);
        this.addresses = addresses;
        this.payouts = payouts;
        this.accounts = accounts;
        this.bookings = bookings;
        this.maids = maids;
        this.locks = locks;
        this.auth = auth;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Says which admin can't delete their own account: by default the only active admin; with admin roles, the only
     * owner ({@code AdminTeamService#isLastOwner}).
     */
    public AccountService withLastAdminRule(java.util.function.Predicate<String> rule) {
        this.lastAdmin = java.util.Objects.requireNonNull(rule);
        return this;
    }

    private boolean onlyActiveAdmin(String accountId) {
        return accounts.findAll(Role.ADMIN).stream().filter(a -> a.status() == AccountStatus.ACTIVE).count() <= 1;
    }

    public Account get(String accountId) {
        return accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account", accountId));
    }

    public Account updateProfile(Principal me, String name, String email) {
        Account updated = accounts.save(get(me.accountId()).withProfile(name, email, clock.instant()));
        audit.record(me, "PROFILE_UPDATED", "account", me.accountId());
        return updated;
    }

    public DeletionCheck deletionCheck(String accountId) {
        Account account = get(accountId);
        Instant now = clock.instant();
        List<Blocker> blockers = new ArrayList<>();
        long upcoming = switch (account.role()) {
            case CUSTOMER -> bookings.findAll().stream()
                    .filter(b -> b.customerId().equals(account.id()))
                    .mapToLong(b -> b.upcomingPaidVisits(now)).sum();
            case PARTNER -> bookings.findAll().stream()
                    .filter(b -> b.maidId().equals(account.maidId()))
                    .filter(b -> b.partnerDecision() != PartnerDecision.DECLINED)
                    .mapToLong(b -> b.upcomingPaidVisits(now)).sum();
            case ADMIN -> 0;
        };
        if (upcoming > 0) {
            blockers.add(new Blocker("UPCOMING_VISITS", account.role() == Role.PARTNER
                    ? "Finish or hand back your upcoming jobs first"
                    : Words.say("account.delete.blocker.upcoming"), upcoming));
        }
        if (account.role() == Role.PARTNER && payouts != null && account.maidId() != null) {
            BigDecimal unpaid = payouts.unpaid(account.maidId());
            if (unpaid.signum() > 0) {
                blockers.add(new Blocker("UNPAID_EARNINGS", "Withdraw your ₹" + unpaid.stripTrailingZeros().toPlainString()
                        + " of earnings first", 1));
            }
        }
        guards.forEach(guard -> guard.check(account).ifPresent(blockers::add));
        if (account.role() == Role.ADMIN && lastAdmin.test(account.id())) {
            blockers.add(new Blocker("LAST_ADMIN", "Add another owner before deleting the last one", 1));
        }
        List<String> removed = account.role() == Role.PARTNER
                ? List.of("Your name, number and bio", "Your profile in customer search")
                : account.role() == Role.CUSTOMER
                ? List.of("Your name, number and email", "Your saved addresses",
                        "Your name and address on past bookings")
                : List.of("Your name, number and email", "Your name and address on past bookings");
        List<String> kept = List.of("Booking and payment records, without your name, as the law requires");
        return new DeletionCheck(blockers.isEmpty(), List.copyOf(blockers), removed, kept);
    }

    /**
     * Deletes an account. {@code confirm} must be {@value #CONFIRM_WORD}. An admin may delete someone else's
     * account; {@code reason} is then required and recorded.
     */
    public Account delete(Principal actor, String accountId, String confirm, String reason) {
        if (!CONFIRM_WORD.equals(confirm == null ? null : confirm.trim())) {
            throw new ValidationException("Type " + CONFIRM_WORD + " to confirm");
        }
        boolean self = actor != null && actor.accountId().equals(accountId);
        if (!self && (reason == null || reason.isBlank())) {
            throw new ValidationException("reason is required when deleting someone else's account");
        }
        DeletionCheck check = deletionCheck(accountId);
        if (!check.allowed()) {
            throw new ConflictException(check.blockers().get(0).message(), "DELETION_BLOCKED");
        }
        Account account = get(accountId);
        Instant now = clock.instant();
        switch (account.role()) {
            case CUSTOMER -> {
                bookings.findAll().stream()
                        .filter(b -> b.customerId().equals(account.id()))
                        .filter(b -> b.customer() != null)
                        .forEach(b -> locks.withLock(b.maidId(), () -> forgetCustomer(b.id())));
                if (addresses != null) {
                    addresses.deleteByAccountId(account.id());
                }
            }
            case PARTNER -> {
                if (account.maidId() != null) {
                    locks.withLock(account.maidId(), () -> maids.findById(account.maidId())
                            .map(maid -> maids.save(maid.retire())).orElse(null));
                }
            }
            case ADMIN -> { }
        }
        Account deleted = accounts.save(account.delete(now));
        auth.signOutEverywhere(accountId);
        audit.record(actor, "ACCOUNT_DELETED", "account", accountId,
                reason == null || reason.isBlank() ? Map.of("role", account.role().name())
                        : Map.of("role", account.role().name(), "reason", reason.trim()));
        return deleted;
    }

    private Booking forgetCustomer(String bookingId) {
        return bookings.findById(bookingId).map(b -> bookings.save(b.withoutCustomerDetails())).orElse(null);
    }
}
