package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.payment.IdempotencyConflictException;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.support.CaseStatus;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reports about visits and what happens to them: complaints about quality, damage claims, and instant refunds when
 * the professional didn't come, did other work or didn't finish. A customer reports within
 * {@link SupportPolicy#reportHours()} of the visit; the support team settles a report with a refund, Money credits,
 * a repeat visit (its value in Money) or the damage cover, or turns it down.
 *
 * <p>Money moves the usual way: a refund through the payment (once per payment, under its refund key, to the card or
 * UPI that paid or to Money) and credits as Money ledger entries keyed by the report, so repeating a decision moves
 * nothing twice. A refund comes off what the professional keeps; credits, a repeat visit and damage cover are paid by
 * the platform.
 */
public final class SupportService {

    /** What a customer sends. {@code occurrenceId} null: the latest visit of the booking that has begun. */
    public record Report(String bookingId, String occurrenceId, SupportKind kind, String description,
                         BigDecimal claimAmount, RefundDestination refundTo) {
    }

    /**
     * What the support team decides. {@code amount} null: the most it can be (the whole payment for a refund, the
     * claim within the cover for damage); a repeat visit is always the visit's full value.
     */
    public record Decision(Outcome outcome, BigDecimal amount, RefundDestination refundTo, String note) {
    }

    /** A report with the visit it is about: the booking's title and the visit's start. */
    public record CaseView(SupportCase supportCase, String title, Instant visitStart) {
    }

    /** One paid visit and what can be reported about it now (never empty where listed). */
    public record VisitOptions(String bookingId, String occurrenceId, String title, Instant start,
                               List<SupportKind> options) {
    }

    /**
     * A booking's reports, and its visits that can be reported now. {@code instantRefunds}: a report of an instant
     * kind is refunded at once (false once the customer has had their instant refunds for now: it is reviewed).
     */
    public record BookingHelp(List<CaseView> cases, List<VisitOptions> visits, boolean instantRefunds) {
    }

    /** Why money came back. */
    public enum RefundReason {
        /** A cancelled visit, by the customer or because nobody could take it. */
        CANCELLED,
        /** A refund after a report. */
        SUPPORT,
        /** Money credits from the support team: credits, a repeat visit or damage cover. */
        CREDITS
    }

    /**
     * Money that came back to the customer. {@code to} BALANCE is in Money at once; ORIGINAL goes back to the
     * {@code method} that paid and arrives by {@code expectedBy}. {@code kind} is the report's, when there was one.
     */
    public record RefundLine(String bookingId, String title, BigDecimal amount, RefundDestination to,
                             PaymentMethod method, Instant at, Instant expectedBy, boolean arrived,
                             RefundReason reason, SupportKind kind) {
    }

    /** Help for one customer: their reports, their refunds and the visits they can report now. */
    public record Mine(List<CaseView> cases, List<RefundLine> refunds, List<VisitOptions> recent,
                       SupportPolicy policy, boolean instantRefunds) {
    }

    /**
     * A report as the support team sees it, with what they need to decide: what was paid and can still be refunded,
     * the visit's full value (for a repeat visit) and what is left of the booking's damage cover.
     */
    public record AdminCase(CaseView view, String customerName, String customerMobile, String professionalName,
                            BigDecimal paid, BigDecimal refundable, BigDecimal visitValue, BigDecimal damageLeft) {
    }

    static final int MAX_DESCRIPTION = 1000;
    private static final int MIN_DESCRIPTION = 10;
    private static final int RECENT_VISITS = 5;

    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final Refunds refunds;
    private final SupportCaseRepository cases;
    private final AccountRepository accounts;
    private final MaidRepository maids;
    private final CatalogueService catalogue;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final Clock clock;
    private final SupportPolicy policy;
    private final SupportEligibility eligibility;
    private final SupportSettlement settlement;

    public SupportService(BookingRepository bookings, PaymentRepository payments, PaymentGateway gateway,
                          WalletLedger ledger, SupportCaseRepository cases, AccountRepository accounts,
                          MaidRepository maids, CatalogueService catalogue, RuleBook rules, MaidLockManager locks,
                          AuditTrail audit, Clock clock, ZoneId zone, SupportPolicy policy) {
        this.bookings = bookings;
        this.payments = payments;
        this.refunds = new Refunds(payments, gateway, ledger);
        this.cases = cases;
        this.accounts = accounts;
        this.maids = maids;
        this.catalogue = catalogue;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
        this.policy = policy;
        this.eligibility = new SupportEligibility(payments, cases, rules, zone, policy);
        this.settlement = new SupportSettlement(bookings, cases, refunds, ledger, locks, eligibility, clock, policy);
    }

    public SupportPolicy policy() {
        return policy;
    }

    // ---------- Customers ----------

    /** The customer's reports, refunds and the visits they can report now. */
    public Mine mine(Principal me) {
        String customerId = customer(me);
        Instant now = clock.instant();
        List<Booking> theirs = bookings.findAll().stream().filter(b -> b.customerId().equals(customerId)).toList();
        Map<String, Booking> byId = theirs.stream().collect(Collectors.toMap(Booking::id, Function.identity()));
        Map<String, String> titles = theirs.stream().collect(Collectors.toMap(Booking::id, this::title));
        List<SupportCase> reports = cases.findByCustomer(customerId);
        List<CaseView> views = reports.stream()
                .filter(c -> byId.containsKey(c.bookingId()))
                .map(c -> view(c, byId.get(c.bookingId()), titles.get(c.bookingId())))
                .toList();
        Map<String, List<SupportCase>> byBooking = reports.stream()
                .collect(Collectors.groupingBy(SupportCase::bookingId));
        List<VisitOptions> recent = theirs.stream()
                .flatMap(b -> eligibility.reportable(b, byBooking.getOrDefault(b.id(), List.of()), titles.get(b.id()), now)
                        .stream())
                .sorted(Comparator.comparing(VisitOptions::start).reversed())
                .limit(RECENT_VISITS)
                .toList();
        return new Mine(views, refundLines(theirs, titles, reports, now), recent, policy,
                eligibility.instantRefundsLeft(customerId, now));
    }

    /** A booking's reports and what can be reported about its visits now. Only the booking's customer or an admin. */
    public BookingHelp forBooking(Principal me, String bookingId) {
        Booking booking = readable(me, bookingId);
        List<SupportCase> reports = cases.findByBooking(bookingId);
        String title = title(booking);
        Instant now = clock.instant();
        return new BookingHelp(reports.stream().map(c -> view(c, booking, title)).toList(),
                eligibility.reportable(booking, reports, title, now), eligibility.instantRefundsLeft(booking.customerId(), now));
    }

    /**
     * Reports a problem with a visit. An instant kind (didn't come, other work, didn't finish) is refunded in full at
     * once unless the customer has had {@link SupportPolicy#instantRefunds()} of those lately, when it waits for the
     * support team like a complaint. Safe to repeat with the same {@code key}: the same report comes back.
     * 409: NOT_REPORTABLE, TOO_LATE_TO_REPORT, ALREADY_REPORTED, ALREADY_REFUNDED, DAMAGE_NOT_COVERED.
     */
    public Idempotent<CaseView> report(Principal me, Report report, String key) {
        String customerId = customer(me);
        if (report.kind() == null) {
            throw ValidationException.field("kind", Words.say("support.sayWhatWentWrong"));
        }
        String description = description(report);
        BigDecimal claim = claim(report);
        Booking booking = own(customerId, report.bookingId());
        if (key != null) {
            Optional<SupportCase> earlier = cases.findByCustomer(customerId).stream()
                    .filter(c -> key.equals(c.requestKey())).findFirst();
            if (earlier.isPresent()) {
                SupportCase c = earlier.get();
                if (!c.bookingId().equals(booking.id()) || c.kind() != report.kind()) {
                    throw IdempotencyConflictException.differentRequest(
                            "This Idempotency-Key was used for another report");
                }
                return new Idempotent<>(view(c, booking, title(booking)), true);
            }
        }
        Instant now = clock.instant();
        boolean instant = report.kind().instant() && eligibility.instantRefundsLeft(customerId, now);
        SupportCase opened = locks.withLock(booking.maidId(), () -> {
            Booking current = own(customerId, booking.id());
            BookingOccurrence occurrence = SupportEligibility.occurrenceFor(current, report.occurrenceId(), now);
            List<SupportCase> reports = cases.findByBooking(current.id());
            SupportEligibility.Refusal refusal = eligibility.refusal(current, occurrence, report.kind(), reports, now);
            if (refusal != null) {
                throw new ConflictException(refusal.message(), refusal.code());
            }
            SupportCase c = SupportCase.open(current.id(), occurrence.id(), customerId, current.maidId(),
                    report.kind(), description, claim, report.refundTo(), now, key);
            return cases.save(c);
        });
        audit.record(me, "SUPPORT_REPORTED", "BOOKING", booking.id(),
                Map.of("case", opened.id(), "kind", opened.kind().name()));
        SupportCase result = opened;
        if (instant) {
            try {
                result = settlement.settle(opened, new Decision(Outcome.REFUND, null, opened.refundTo(), null), null);
            } catch (ConflictException | PaymentGatewayException e) {
                // Left open: the support team refunds it by hand. The customer still sees the report.
                result = opened;
            }
        }
        Booking after = bookings.findById(booking.id()).orElse(booking);
        return new Idempotent<>(view(result, after, title(after)), false);
    }

    // ---------- The support team ----------

    /** Every report, open ones first, then newest first; {@code status} null for all. */
    public List<AdminCase> all(Principal admin, CaseStatus status) {
        requireAdmin(admin);
        return cases.findAll().stream()
                .filter(c -> status == null || c.status() == status)
                .sorted(Comparator.comparing((SupportCase c) -> !c.isOpen())
                        .thenComparing(SupportCase::openedAt, Comparator.reverseOrder()))
                .map(this::adminCase)
                .flatMap(Optional::stream)
                .toList();
    }

    /** Settles an open report (409 CASE_CLOSED otherwise). See {@link Decision}. */
    public AdminCase decide(Principal admin, String caseId, Decision decision) {
        requireAdmin(admin);
        if (decision == null || decision.outcome() == null) {
            throw ValidationException.field("outcome", "Choose how to settle the report");
        }
        SupportCase supportCase = cases.findById(caseId).orElseThrow(() -> new NotFoundException("Report", caseId));
        SupportCase settled = settlement.settle(supportCase, decision, admin);
        audit.record(admin, "SUPPORT_SETTLED", "BOOKING", settled.bookingId(), Map.of(
                "case", settled.id(),
                "outcome", settled.resolution().outcome().name(),
                "amount", settled.resolution().amount().toPlainString()));
        return adminCase(settled).orElseThrow(() -> new NotFoundException("Booking", settled.bookingId()));
    }

    // ---------- Refunds the customer can follow ----------

    private List<RefundLine> refundLines(List<Booking> theirs, Map<String, String> titles, List<SupportCase> reports,
                                         Instant now) {
        Map<String, SupportCase> refundedByReport = reports.stream()
                .filter(c -> c.resolution() != null && c.resolution().outcome() == Outcome.REFUND)
                .collect(Collectors.toMap(SupportCase::occurrenceId, Function.identity(), (a, b) -> a));
        List<RefundLine> lines = new ArrayList<>();
        for (Booking booking : theirs) {
            for (PaymentRecord p : payments.findByBookingId(booking.id())) {
                if (p.status() != PaymentStatus.REFUNDED || p.refundedAmount() == null
                        || p.refundedAmount().signum() <= 0 || p.refundedAt() == null) {
                    continue;
                }
                RefundDestination to = p.refundedTo() == null ? RefundDestination.ORIGINAL : p.refundedTo();
                Instant expected = to == RefundDestination.BALANCE ? p.refundedAt()
                        : p.refundedAt().plus(Duration.ofDays(policy.refundDays()));
                SupportCase report = refundedByReport.get(p.occurrenceId());
                lines.add(new RefundLine(booking.id(), titles.get(booking.id()), p.refundedAmount(), to, p.method(),
                        p.refundedAt(), expected, !now.isBefore(expected),
                        report == null ? RefundReason.CANCELLED : RefundReason.SUPPORT,
                        report == null ? null : report.kind()));
            }
        }
        for (SupportCase c : reports) {
            if (c.resolution() != null && c.resolution().outcome().credited() && titles.containsKey(c.bookingId())) {
                lines.add(new RefundLine(c.bookingId(), titles.get(c.bookingId()), c.resolution().amount(),
                        RefundDestination.BALANCE, null, c.resolution().resolvedAt(), c.resolution().resolvedAt(),
                        true, RefundReason.CREDITS, c.kind()));
            }
        }
        lines.sort(Comparator.comparing(RefundLine::at).reversed());
        return lines;
    }

    // ---------- Reading ----------

    private Optional<AdminCase> adminCase(SupportCase c) {
        Optional<Booking> found = bookings.findById(c.bookingId());
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Booking booking = found.get();
        BookingOccurrence occurrence = booking.occurrence(c.occurrenceId());
        Optional<Account> customer = accounts.findById(c.customerId());
        String professional = maids.findById(booking.maidId()).map(Maid::name).orElse(null);
        BigDecimal paid = payments.findByBookingId(booking.id()).stream()
                .filter(p -> p.occurrenceId().equals(occurrence.id())
                        && (p.status() == PaymentStatus.SUCCEEDED || p.status() == PaymentStatus.REFUNDED))
                .map(PaymentRecord::amount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        BigDecimal refundable = refunds.refundable(booking.id(), occurrence.id()).stream()
                .map(PaymentRecord::amount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return Optional.of(new AdminCase(view(c, booking, title(booking)),
                customer.map(Account::name).orElse(null), customer.map(Account::mobile).orElse(null), professional,
                paid, refundable, SupportEligibility.visitValue(occurrence), eligibility.damageLeft(booking, cases.findByBooking(booking.id()))));
    }

    private CaseView view(SupportCase c, Booking booking, String title) {
        Instant start = booking.occurrences().stream().filter(o -> o.id().equals(c.occurrenceId())).findFirst()
                .map(o -> o.slot().start()).orElse(null);
        return new CaseView(c, title, start);
    }

    private String title(Booking booking) {
        List<BookingTask> tasks = catalogue.tasksOf(booking);
        if (tasks.isEmpty()) {
            return Words.say("support.yourVisit");
        }
        return tasks.size() > 1
                ? Words.say("booking.display.title.more", "name", tasks.get(0).name(), "count", tasks.size() - 1)
                : tasks.get(0).name();
    }

    private String description(Report report) {
        String text = report.description() == null ? "" : report.description().strip();
        if (text.length() > MAX_DESCRIPTION) {
            throw ValidationException.field("description", Words.say("support.tooLong", "count", MAX_DESCRIPTION));
        }
        if (report.kind().needsDescription() && text.length() < MIN_DESCRIPTION) {
            throw ValidationException.field("description", Words.say("support.tellUsWhatHappened"));
        }
        return text;
    }

    private BigDecimal claim(Report report) {
        if (report.kind() != SupportKind.DAMAGE) {
            return null;
        }
        if (report.claimAmount() == null) {
            throw ValidationException.field("claimAmount", Words.say("support.enterWhatDamageCost"));
        }
        return SupportSettlement.money(report.claimAmount(), "claimAmount", policy.damageCover());
    }

    private Booking readable(Principal me, String bookingId) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
        if (me.is(Role.ADMIN)) {
            return booking;
        }
        if (!me.is(Role.CUSTOMER) || !booking.customerId().equals(me.accountId())) {
            throw new ForbiddenException(Words.say("support.thisBookingIsnYours"), "NOT_YOURS");
        }
        return booking;
    }

    private Booking own(String customerId, String bookingId) {
        if (bookingId == null) {
            throw new NotFoundException("Booking", "");
        }
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
        if (!booking.customerId().equals(customerId)) {
            throw new ForbiddenException(Words.say("support.thisBookingIsnYours"), "NOT_YOURS");
        }
        return booking;
    }

    private static String customer(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
        return me.accountId();
    }

    private static void requireAdmin(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.ADMIN);
    }
}
