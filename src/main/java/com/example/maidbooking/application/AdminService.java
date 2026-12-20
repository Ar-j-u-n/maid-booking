package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Wallet;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the operations team does in the admin portal: the dashboard, reviewing and editing professionals,
 * customers, finding and fixing bookings, and deleting accounts. Every change is written to the audit log with
 * the admin who made it; changes that affect someone else (reject, suspend, cancel, reassign, delete) need a
 * reason. Money changes stay in {@link WalletService#adjust} and refunds in {@link CancellationService}.
 */
public final class AdminService {

    /**
     * One professional in the partners list. {@code accountId} is null until they first sign in. {@code city} is
     * a catalogue id and {@code cityName} its name; {@code locality} is the area.
     */
    public record PartnerRow(String maidId, String accountId, String name, String mobile, String locality,
                             Set<Skill> skills, double rating, int reviewCount, PartnerStatus status,
                             long upcomingJobs, String city, String cityName) {
    }

    public record CustomerRow(String accountId, String name, String mobile, AccountStatus status, Instant joinedAt,
                              long bookings, long upcomingVisits, BigDecimal balance) {
    }

    /** One booking in a list: its next visit still to come, or its last one; {@code reference} as customers see it. */
    public record BookingRow(String id, String reference, Skill service, BookingStatus status, Instant start,
                             String maidId, String maidName, String customerId, String customerName, String locality,
                             BigDecimal total, PartnerDecision decision, VisitStatus visit) {
    }

    /** Today's visits (market time), by where they stand. */
    public record VisitCounts(long upcoming, long inProgress, long completed, long cancelled, long unpaid) {
    }

    /** {@code waitlist}: the cities people asked us to come to, most asked first. */
    public record Dashboard(LocalDate day, long partnersWaiting, long partnersApproved, long partnersSuspended,
                            long customers, VisitCounts visitsToday, long awaitingAcceptance,
                            BigDecimal collectedToday, BigDecimal refundedToday, BigDecimal walletLiability,
                            List<PartnerRow> applications, List<CityService.WaitlistCount> waitlist) {
    }

    public record PartnerDetail(Maid maid, Account account, PartnerRow row, List<BookingRow> jobs) {
    }

    public record CustomerDetail(Account account, CustomerRow row, Wallet wallet, List<BookingRow> bookings) {
    }

    /** An admin's edit of a professional. Null fields keep their value. {@code city} is a catalogue id. */
    public record PartnerEdit(String name, String locality, String bio, List<String> languages,
                              Integer experienceYears, String city) {
    }

    private static final int LIST_LIMIT = 200;

    private final AccountRepository accounts;
    private final MaidRepository maids;
    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final WalletService wallets;
    private final AccountService accountService;
    private final AuthService auth;
    private final CancellationService cancellations;
    private final AvailabilityService availability;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final CityService cities;
    private final Clock clock;
    private final ZoneId zone;

    public AdminService(AccountRepository accounts, MaidRepository maids, BookingRepository bookings,
                        PaymentRepository payments, WalletService wallets, AccountService accountService,
                        AuthService auth, CancellationService cancellations, AvailabilityService availability,
                        MaidLockManager locks, AuditTrail audit, CityService cities, Clock clock, ZoneId zone) {
        this.cities = cities;
        this.accounts = accounts;
        this.maids = maids;
        this.bookings = bookings;
        this.payments = payments;
        this.wallets = wallets;
        this.accountService = accountService;
        this.auth = auth;
        this.cancellations = cancellations;
        this.availability = availability;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
        this.zone = zone;
    }

    // ---- Dashboard -------------------------------------------------------------------------------------------

    public Dashboard dashboard() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(zone));
        List<Maid> all = maids.findAll();
        List<Booking> every = bookings.findAll().stream().map(b -> b.expireLapsedHolds(now)).toList();
        List<BookingOccurrence> todays = every.stream().flatMap(b -> b.occurrences().stream())
                .filter(o -> o.slot().start().atZone(zone).toLocalDate().equals(today)).toList();
        VisitCounts counts = new VisitCounts(
                todays.stream().filter(o -> o.status() == OccurrenceStatus.CONFIRMED
                        && o.visitStatus() == VisitStatus.SCHEDULED).count(),
                todays.stream().filter(o -> o.visitStatus() == VisitStatus.IN_PROGRESS).count(),
                todays.stream().filter(o -> o.visitStatus() == VisitStatus.COMPLETED).count(),
                todays.stream().filter(o -> o.status() == OccurrenceStatus.CANCELLED).count(),
                todays.stream().filter(o -> o.status() == OccurrenceStatus.PENDING_PAYMENT).count());
        long awaiting = every.stream().filter(b -> b.partnerDecision() == PartnerDecision.PENDING)
                .filter(b -> b.upcomingPaidVisits(now) > 0).count();
        List<PaymentRecord> paid = every.stream().flatMap(b -> payments.findByBookingId(b.id()).stream()).toList();
        BigDecimal collected = paid.stream().filter(p -> p.status() != PaymentStatus.FAILED)
                .filter(p -> isOn(p.createdAt(), today)).map(PaymentRecord::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal refunded = paid.stream().filter(p -> p.refundedAt() != null && isOn(p.refundedAt(), today))
                .map(PaymentRecord::refundedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Account> customers = accounts.findAll(Role.CUSTOMER).stream()
                .filter(a -> a.status() != AccountStatus.DELETED).toList();
        BigDecimal liability = customers.stream().map(a -> wallets.wallet(a.id()).total())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<PartnerRow> applications = all.stream().filter(m -> m.status() == PartnerStatus.APPLIED)
                .sorted(Comparator.comparing(Maid::name, String.CASE_INSENSITIVE_ORDER))
                .map(m -> partnerRow(m, every, now)).toList();
        return new Dashboard(today, applications.size(), countWith(all, PartnerStatus.APPROVED),
                countWith(all, PartnerStatus.SUSPENDED), customers.size(), counts, awaiting, collected, refunded,
                liability, applications, cities.waitlistSummary());
    }

    // ---- Professionals ---------------------------------------------------------------------------------------

    /** {@code status} null lists everyone but the deleted. {@code query} matches name, number, area or id. */
    public List<PartnerRow> partners(PartnerStatus status, String query) {
        return partners(status, query, null);
    }

    /** As {@link #partners(PartnerStatus, String)}, only in {@code city} (a catalogue id or name) when given. */
    public List<PartnerRow> partners(PartnerStatus status, String query, String city) {
        String cityId = isBlank(city) ? null : Cities.require(city, "city").id();
        Instant now = clock.instant();
        List<Booking> every = bookings.findAll();
        return maids.findAll().stream()
                .filter(m -> status == null ? m.status() != PartnerStatus.DELETED : m.status() == status)
                .filter(m -> cityId == null || m.isIn(cityId))
                .filter(m -> matches(query, m.id(), m.name(), m.locality(), m.profile().mobile()))
                .sorted(Comparator.comparing((Maid m) -> m.status() != PartnerStatus.APPLIED)
                        .thenComparing(Maid::name, String.CASE_INSENSITIVE_ORDER))
                .limit(LIST_LIMIT)
                .map(m -> partnerRow(m, every, now)).toList();
    }

    public PartnerDetail partner(String maidId) {
        Maid maid = maid(maidId);
        Instant now = clock.instant();
        List<Booking> theirs = bookings.findAll().stream().filter(b -> b.maidId().equals(maidId)).toList();
        return new PartnerDetail(maid, accounts.findByMaidId(maidId).orElse(null), partnerRow(maid, theirs, now),
                rows(theirs.stream(), now));
    }

    /** Approve, reject, suspend or reinstate. Reject and suspend need a reason; suspending signs them out. */
    public PartnerDetail setPartnerStatus(Principal admin, String maidId, PartnerStatus target, String reason) {
        if (target == null || target == PartnerStatus.DELETED || target == PartnerStatus.APPLIED) {
            throw new ValidationException("status must be APPROVED, REJECTED or SUSPENDED (delete has its own call)");
        }
        if ((target == PartnerStatus.REJECTED || target == PartnerStatus.SUSPENDED) && isBlank(reason)) {
            throw new ValidationException("reason is required to " + (target == PartnerStatus.REJECTED
                    ? "reject" : "suspend") + " a professional");
        }
        PartnerStatus before = maid(maidId).status();
        locks.withLock(maidId, () -> maids.save(maid(maidId).moveTo(target)));
        if (target == PartnerStatus.SUSPENDED) {
            accounts.findByMaidId(maidId).ifPresent(a -> auth.signOutEverywhere(a.id()));
        }
        String action = switch (target) {
            case APPROVED -> before == PartnerStatus.SUSPENDED ? "PARTNER_REINSTATED" : "PARTNER_APPROVED";
            case REJECTED -> "PARTNER_REJECTED";
            default -> "PARTNER_SUSPENDED";
        };
        audit.record(admin, action, "maid", maidId, withReason(Map.of("from", before.name()), reason));
        return partner(maidId);
    }

    public PartnerDetail editPartner(Principal admin, String maidId, PartnerEdit edit) {
        locks.withLock(maidId, () -> {
            Maid maid = maid(maidId);
            MaidProfile old = maid.profile();
            MaidProfile profile = new MaidProfile(
                    edit.bio() == null ? old.bio() : edit.bio(),
                    edit.languages() == null ? old.languages() : edit.languages(),
                    edit.experienceYears() == null ? old.experienceYears() : edit.experienceYears(),
                    old.reviewCount(), old.mobile());
            String city = edit.city() == null ? maid.city() : Cities.require(edit.city(), "city").id();
            String locality = edit.locality() == null && city.equals(maid.city()) ? maid.locality()
                    : Areas.clean(maids, city, edit.locality() == null ? maid.locality() : edit.locality(), maidId);
            return maids.save(maid.withDetails(edit.name() == null ? maid.name() : edit.name(), locality, city,
                    profile));
        });
        audit.record(admin, "PARTNER_EDITED", "maid", maidId, edit.city() == null ? Map.of()
                : Map.of("city", maid(maidId).city()));
        return partner(maidId);
    }

    /** What deleting them would remove and keep, and anything that has to be sorted out first. */
    public AccountService.DeletionCheck partnerDeletionCheck(String maidId) {
        Optional<Account> account = accounts.findByMaidId(maidId).filter(a -> a.status() != AccountStatus.DELETED);
        if (account.isPresent()) {
            return accountService.deletionCheck(account.get().id());
        }
        long upcoming = upcomingJobs(maidId, bookings.findAll(), clock.instant());
        List<AccountService.Blocker> blockers = upcoming == 0 ? List.of() : List.of(new AccountService.Blocker(
                "UPCOMING_VISITS", "Cancel or reassign their upcoming jobs first", upcoming));
        return new AccountService.DeletionCheck(blockers.isEmpty(), blockers,
                List.of("Their name, number and bio", "Their profile in customer search"),
                List.of("Booking and payment records, without their name, as the law requires"));
    }

    /** Deletes a professional (their account too, if they have one). {@code confirm} must be DELETE. */
    public PartnerDetail deletePartner(Principal admin, String maidId, String confirm, String reason) {
        Optional<Account> account = accounts.findByMaidId(maidId).filter(a -> a.status() != AccountStatus.DELETED);
        if (account.isPresent()) {
            accountService.delete(admin, account.get().id(), confirm, reason);
            return partner(maidId);
        }
        if (!AccountService.CONFIRM_WORD.equals(confirm == null ? null : confirm.trim())) {
            throw new ValidationException("Type " + AccountService.CONFIRM_WORD + " to confirm");
        }
        if (isBlank(reason)) {
            throw new ValidationException("reason is required when deleting someone else's account");
        }
        AccountService.DeletionCheck check = partnerDeletionCheck(maidId);
        if (!check.allowed()) {
            throw new ConflictException(check.blockers().get(0).message(), "DELETION_BLOCKED");
        }
        locks.withLock(maidId, () -> maids.save(maid(maidId).retire()));
        audit.record(admin, "PARTNER_DELETED", "maid", maidId, Map.of("reason", reason.trim()));
        return partner(maidId);
    }

    // ---- Customers -------------------------------------------------------------------------------------------

    /** Customers who are not deleted, newest first. {@code query} matches name, number, email or id. */
    public List<CustomerRow> customers(String query) {
        Instant now = clock.instant();
        List<Booking> every = bookings.findAll();
        return accounts.findAll(Role.CUSTOMER).stream()
                .filter(a -> a.status() != AccountStatus.DELETED)
                .filter(a -> matches(query, a.id(), a.name(), a.mobile(), a.email()))
                .limit(LIST_LIMIT)
                .map(a -> customerRow(a, every, now)).toList();
    }

    public CustomerDetail customer(String accountId) {
        Account account = customerAccount(accountId);
        Instant now = clock.instant();
        List<Booking> theirs = bookings.findAll().stream().filter(b -> b.customerId().equals(accountId)).toList();
        return new CustomerDetail(account, customerRow(account, theirs, now), wallets.wallet(accountId),
                rows(theirs.stream(), now));
    }

    public CustomerDetail editCustomer(Principal admin, String accountId, String name, String email) {
        Account account = customerAccount(accountId);
        accounts.save(account.withProfile(name == null ? account.name() : name,
                email == null ? account.email() : email, clock.instant()));
        audit.record(admin, "ACCOUNT_EDITED", "account", accountId);
        return customer(accountId);
    }

    /** Suspend (signs them out everywhere; needs a reason) or reactivate any account but your own. */
    public Account setAccountStatus(Principal admin, String accountId, AccountStatus target, String reason) {
        if (target != AccountStatus.ACTIVE && target != AccountStatus.SUSPENDED) {
            throw new ValidationException("status must be ACTIVE or SUSPENDED (delete has its own call)");
        }
        if (admin != null && admin.accountId().equals(accountId)) {
            throw new ConflictException("You can't change your own account's status", "OWN_ACCOUNT");
        }
        if (target == AccountStatus.SUSPENDED && isBlank(reason)) {
            throw new ValidationException("reason is required to suspend an account");
        }
        Account account = accountService.get(accountId);
        if (account.status() == target) {
            return account;
        }
        Account saved = accounts.save(account.withStatus(target, clock.instant()));
        if (target == AccountStatus.SUSPENDED) {
            auth.signOutEverywhere(accountId);
        }
        audit.record(admin, target == AccountStatus.SUSPENDED ? "ACCOUNT_SUSPENDED" : "ACCOUNT_REACTIVATED",
                "account", accountId, withReason(Map.of("role", account.role().name()), reason));
        return saved;
    }

    // ---- Bookings --------------------------------------------------------------------------------------------

    /**
     * Newest visit first. {@code query} matches the booking id or its reference (#EBBF98F0), the customer's name
     * or number, or the professional's name; {@code day} keeps bookings with a visit on that day; {@code status}
     * their status.
     */
    public List<BookingRow> bookings(String query, LocalDate day, BookingStatus status) {
        Instant now = clock.instant();
        Map<String, Maid> byId = maidsById();
        Stream<Booking> found = bookings.findAll().stream()
                .map(b -> b.expireLapsedHolds(now))
                .filter(b -> status == null || b.status() == status)
                .filter(b -> day == null || b.occurrences().stream()
                        .anyMatch(o -> o.slot().start().atZone(zone).toLocalDate().equals(day)))
                .filter(b -> {
                    Maid maid = byId.get(b.maidId());
                    return matches(query, b.id(), Labels.reference(b.id()), b.customerId(),
                            maid == null ? null : maid.name(),
                            b.customer() == null ? null : b.customer().name(),
                            b.customer() == null ? null : b.customer().mobile());
                });
        return rows(found, now).stream().limit(LIST_LIMIT).toList();
    }

    /** The booking's audit trail, newest first: what happened to it and the team's notes. */
    public List<AuditEntry> history(String bookingId) {
        booking(bookingId);
        return audit.recent(100, bookingId, null);
    }

    public List<AuditEntry> addNote(Principal admin, String bookingId, String note) {
        booking(bookingId);
        if (isBlank(note) || note.trim().length() > 500) {
            throw new ValidationException("A note is 1 to 500 characters");
        }
        audit.record(admin, "BOOKING_NOTE", "booking", bookingId, Map.of("note", note.trim()));
        return history(bookingId);
    }

    /** Cancels on the customer's behalf, under the booking's own refund rules. */
    public CancellationResult cancelBooking(Principal admin, String bookingId, CancellationScope scope,
                                            String occurrenceId, RefundDestination refundTo, String reason) {
        if (isBlank(reason)) {
            throw new ValidationException("reason is required to cancel a customer's booking");
        }
        CancellationResult result = cancellations.cancel(new CancelCommand(bookingId,
                scope == null ? CancellationScope.SINGLE_OCCURRENCE : scope, occurrenceId, refundTo));
        audit.record(admin, "BOOKING_CANCELLED", "booking", bookingId,
                Map.of("reason", reason.trim(), "refunded", result.totalRefunded().toPlainString()));
        return result;
    }

    /**
     * Moves a booking to another approved professional who offers the service and is free for every visit
     * still to come. They have to accept it afresh. The customer's price doesn't change.
     */
    public Booking reassign(Principal admin, String bookingId, String newMaidId, String reason) {
        if (isBlank(reason)) {
            throw new ValidationException("reason is required to reassign a booking");
        }
        Booking current = booking(bookingId);
        Maid target = maid(newMaidId);
        if (!target.isListed()) {
            throw new ConflictException(target.name() + " isn't taking bookings", "PARTNER_NOT_LISTED");
        }
        var missing = current.requiredSkills().stream().filter(skill -> !target.offers(skill)).findFirst();
        if (missing.isPresent()) {
            throw new ConflictException(target.name() + " doesn't offer "
                    + missing.get().name().toLowerCase(Locale.ROOT).replace('_', ' '), "SERVICE_NOT_OFFERED");
        }
        String from = current.maidId();
        Booking moved = inOrder(from, newMaidId, () -> {
            Instant now = clock.instant();
            Booking fresh = booking(bookingId).expireLapsedHolds(now);
            Maid newMaid = maid(newMaidId);
            boolean free = fresh.occurrences().stream()
                    .filter(BookingOccurrence::isActive).filter(o -> !o.hasStartedBy(now))
                    .allMatch(o -> availability.isAvailable(newMaid, o.slot()));
            if (!free) {
                throw new ConflictException(newMaid.name() + " isn't free at every visit's time", "SLOT_UNAVAILABLE");
            }
            return bookings.save(fresh.reassignTo(newMaidId, now));
        });
        audit.record(admin, "BOOKING_REASSIGNED", "booking", bookingId,
                Map.of("from", from, "to", newMaidId, "reason", reason.trim()));
        return moved;
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------

    private <T> T inOrder(String a, String b, Supplier<T> action) {
        String first = a.compareTo(b) <= 0 ? a : b;
        String second = first.equals(a) ? b : a;
        return locks.withLock(first, () -> locks.withLock(second, action));
    }

    private PartnerRow partnerRow(Maid maid, List<Booking> every, Instant now) {
        Account account = accounts.findByMaidId(maid.id()).orElse(null);
        return new PartnerRow(maid.id(), account == null ? null : account.id(), maid.name(),
                maid.profile().mobile(), maid.locality(), maid.skills(), maid.rating(), maid.profile().reviewCount(),
                maid.status(), upcomingJobs(maid.id(), every, now), maid.city(),
                Cities.byId(maid.city()).map(City::name).orElse(maid.city()));
    }

    private static long upcomingJobs(String maidId, List<Booking> every, Instant now) {
        return every.stream().filter(b -> b.maidId().equals(maidId))
                .filter(b -> b.partnerDecision() != PartnerDecision.DECLINED)
                .mapToLong(b -> b.upcomingPaidVisits(now)).sum();
    }

    private CustomerRow customerRow(Account account, List<Booking> every, Instant now) {
        List<Booking> theirs = every.stream().filter(b -> b.customerId().equals(account.id())).toList();
        return new CustomerRow(account.id(), account.name(), account.mobile(), account.status(), account.createdAt(),
                theirs.size(), theirs.stream().mapToLong(b -> b.upcomingPaidVisits(now)).sum(),
                wallets.wallet(account.id()).total());
    }

    private List<BookingRow> rows(Stream<Booking> found, Instant now) {
        Map<String, Maid> byId = maidsById();
        Map<String, String> names = new HashMap<>();
        return found.map(b -> b.expireLapsedHolds(now)).map(b -> {
            BookingOccurrence shown = b.occurrences().stream()
                    .filter(o -> o.isActive() && !o.hasEndedBy(now)).findFirst()
                    .orElse(b.occurrences().get(b.occurrences().size() - 1));
            Maid maid = byId.get(b.maidId());
            String customerName = b.customer() != null && !b.customer().name().isBlank() ? b.customer().name()
                    : names.computeIfAbsent(b.customerId(),
                            id -> accounts.findById(id).map(Account::name).orElse(null));
            return new BookingRow(b.id(), Labels.reference(b.id()), b.service(), b.status(), shown.slot().start(),
                    b.maidId(), maid == null ? null : maid.name(), b.customerId(), customerName,
                    maid == null ? null : maid.locality(), b.activeTotal(), b.partnerDecision(), shown.visitStatus());
        }).sorted(Comparator.comparing(BookingRow::start).reversed()).toList();
    }

    private Map<String, Maid> maidsById() {
        return maids.findAll().stream().collect(Collectors.toMap(Maid::id, m -> m, (a, b) -> a));
    }

    private Maid maid(String maidId) {
        return maids.findById(maidId).orElseThrow(() -> new NotFoundException("Professional", maidId));
    }

    private Booking booking(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    private Account customerAccount(String accountId) {
        Account account = accountService.get(accountId);
        if (account.role() != Role.CUSTOMER) {
            throw new NotFoundException("Customer", accountId);
        }
        return account;
    }

    private boolean isOn(Instant at, LocalDate day) {
        return at != null && at.atZone(zone).toLocalDate().equals(day);
    }

    private static long countWith(List<Maid> all, PartnerStatus status) {
        return all.stream().filter(m -> m.status() == status).count();
    }

    private static boolean matches(String query, String... fields) {
        if (isBlank(query)) {
            return true;
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        String digits = q.replaceAll("[^0-9]", "");
        for (String field : fields) {
            if (field == null) {
                continue;
            }
            String f = field.toLowerCase(Locale.ROOT);
            if (f.contains(q) || (digits.length() >= 4 && digits.length() == q.replaceAll("[\\s+-]", "").length()
                    && f.replaceAll("[^0-9]", "").contains(digits))) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, String> withReason(Map<String, String> detail, String reason) {
        if (isBlank(reason)) {
            return detail;
        }
        HashMap<String, String> all = new HashMap<>(detail);
        all.put("reason", reason.trim());
        return Map.copyOf(all);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
