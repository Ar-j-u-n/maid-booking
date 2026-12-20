package com.example.maidbooking.application;

import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.domain.partner.PayoutAccount;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * A professional's statement: what each visit earned (the price less commission, plus the whole tip), the
 * late-cancellation fees kept for them, and what was sent to their UPI. Earnings come from the jobs themselves,
 * so they can't drift from the bookings; payouts are entries in the professional's own ledger
 * ({@value #LEDGER_PREFIX}{@code <maidId>}), one per withdrawal key, so a repeated withdrawal sends nothing more.
 * Payouts are simulated: no money leaves. They go to the professional's UPI ID ({@link PayoutAccountRepository}); a
 * withdrawal without one is refused.
 */
public final class PayoutService {

    public static final String LEDGER_PREFIX = "payouts:";
    public static final BigDecimal MINIMUM = new BigDecimal("100.00");

    /** Where a line of the statement came from. */
    public enum Kind { VISIT, CANCELLATION_FEE, PAYOUT }

    /**
     * One line of the statement, newest first.
     *
     * @param amount     what the line adds to (or, for a payout, takes from) the balance
     * @param paid       what the customer paid for the visit, less refunds (null for a payout)
     * @param commission the platform's share (null for a payout)
     * @param tip        the tip, all of it the professional's (null for a payout)
     * @param boost      the customer's boost, all of it the professional's (null for a payout)
     */
    public record Line(String id, Kind kind, Instant at, String bookingId, String service, BigDecimal amount,
                       BigDecimal paid, BigDecimal commission, BigDecimal tip, BigDecimal boost, String note) {
    }

    /** {@code payTo}: the UPI ID payouts go to, null until the professional adds one. */
    public record Statement(BigDecimal earned, BigDecimal paidOut, BigDecimal available, BigDecimal minimum,
                            int commissionPercent, List<Line> lines, String payTo) {
    }

    private final EarningsService earnings;
    private final LedgerRepository ledger;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final PayoutAccountRepository payoutAccounts;
    private final Clock clock;
    private final ZoneId zone;

    public PayoutService(EarningsService earnings, LedgerRepository ledger, MaidLockManager locks, AuditTrail audit,
                         PayoutAccountRepository payoutAccounts, Clock clock, ZoneId zone) {
        this.payoutAccounts = payoutAccounts;
        this.earnings = earnings;
        this.ledger = ledger;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
        this.zone = zone;
    }

    public Statement statement(String maidId) {
        LocalDate today = clock.instant().atZone(zone).toLocalDate();
        EarningsService.Earnings all = earnings.earnings(maidId, LocalDate.of(2000, 1, 1), today.plusYears(1));
        List<Line> lines = new ArrayList<>();
        for (Job job : all.jobs()) {
            boolean completed = job.occurrence().visitStatus() == VisitStatus.COMPLETED;
            BigDecimal paid = job.kept().setScale(2, RoundingMode.HALF_UP);
            BigDecimal tip = completed ? job.occurrence().tip().setScale(2) : zero();
            BigDecimal boost = completed ? job.occurrence().boost().setScale(2) : zero();
            Instant at = completed && job.occurrence().completedAt() != null ? job.occurrence().completedAt()
                    : job.occurrence().slot().start();
            lines.add(new Line(job.occurrence().id(), completed ? Kind.VISIT : Kind.CANCELLATION_FEE, at,
                    job.booking().id(), job.booking().service().name(), job.payout(), paid,
                    paid.subtract(job.payout()).max(BigDecimal.ZERO), tip, boost, null));
        }
        BigDecimal paidOut = zero();
        for (LedgerEntry entry : ledger.findByAccount(LEDGER_PREFIX + maidId)) {
            paidOut = paidOut.add(entry.amount().negate());
            lines.add(new Line(entry.id(), Kind.PAYOUT, entry.createdAt(), null, null, entry.amount(), null, null,
                    null, null, entry.note()));
        }
        // Newest first. A payout at the same instant as an earning came after it (it can only spend what was earned).
        lines.sort(Comparator.comparing(Line::at).reversed()
                .thenComparing(line -> line.kind() == Kind.PAYOUT ? 0 : 1)
                .thenComparing(Line::id));
        BigDecimal earned = all.total();
        return new Statement(earned, paidOut, earned.subtract(paidOut).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP),
                MINIMUM, all.commissionPercent(), List.copyOf(lines),
                payoutAccounts.findByMaid(maidId).map(PayoutAccount::upiId).orElse(null));
    }

    /** What deleting the account would leave unpaid. */
    public BigDecimal unpaid(String maidId) {
        return maidId == null ? zero() : statement(maidId).available();
    }

    /**
     * Sends {@code amount} of the available balance to the professional's UPI ID (simulated; 409 UPI_ID_MISSING
     * without one). From
     * ₹100 up to the whole balance; less only when it is everything that's left.
     * The same key again changes nothing and answers with the statement.
     */
    public Statement withdraw(Principal me, String maidId, BigDecimal amount, IdempotencyKey key) {
        String account = LEDGER_PREFIX + maidId;
        String reference = "payout:" + key.value();
        return locks.withLock(account, () -> {
            if (ledger.findByReference(account, reference).isPresent()) {
                return statement(maidId);
            }
            String upiId = payoutAccounts.findByMaid(maidId).map(PayoutAccount::upiId)
                    .orElseThrow(() -> new ConflictException("Add your UPI ID before withdrawing: payouts go to it",
                            "UPI_ID_MISSING"));
            if (amount == null || amount.signum() <= 0 || amount.scale() > 2) {
                throw new ValidationException("amount: enter an amount in rupees");
            }
            BigDecimal available = statement(maidId).available();
            if (amount.compareTo(available) > 0) {
                throw new ValidationException("amount: you have ₹" + available.toPlainString() + " to withdraw");
            }
            if (amount.compareTo(MINIMUM) < 0 && amount.compareTo(available) != 0) {
                throw new ValidationException("amount: withdraw at least ₹100, or everything you have");
            }
            ledger.append(List.of(LedgerEntry.debit(account, Bucket.CASH, EntryType.PAYOUT, amount, reference,
                    "Sent to " + upiId + " (simulated)", clock.instant())));
            audit.record(me, "PAYOUT_SENT", "maid", maidId, Map.of("amount", amount.toPlainString(), "upiId", upiId));
            return statement(maidId);
        });
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }
}
