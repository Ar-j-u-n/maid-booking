package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.Resolution;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Settles a report: moves the money for the decision and closes it, under the professional's lock so two decisions
 * on one report can't both move money. A refund goes through the payment (once per payment, under its refund key);
 * credits, a repeat visit and damage cover are Money ledger entries keyed by the report, so repeating moves nothing
 * twice.
 */
final class SupportSettlement {

    private final BookingRepository bookings;
    private final SupportCaseRepository cases;
    private final Refunds refunds;
    private final WalletLedger ledger;
    private final MaidLockManager locks;
    private final SupportEligibility eligibility;
    private final Clock clock;
    private final SupportPolicy policy;

    SupportSettlement(BookingRepository bookings, SupportCaseRepository cases, Refunds refunds, WalletLedger ledger,
                      MaidLockManager locks, SupportEligibility eligibility, Clock clock, SupportPolicy policy) {
        this.bookings = bookings;
        this.cases = cases;
        this.refunds = refunds;
        this.ledger = ledger;
        this.locks = locks;
        this.eligibility = eligibility;
        this.clock = clock;
        this.policy = policy;
    }

    /**
     * Moves the money for {@code decision} and closes the report, under the professional's lock so two decisions on
     * one report can't both move money. {@code admin} null: settled automatically (an instant refund).
     */
    SupportCase settle(SupportCase supportCase, SupportService.Decision decision, Principal admin) {
        Booking booking = bookings.findById(supportCase.bookingId())
                .orElseThrow(() -> new NotFoundException("Booking", supportCase.bookingId()));
        return locks.withLock(booking.maidId(), () -> {
            SupportCase current = cases.findById(supportCase.id()).orElseThrow();
            if (!current.isOpen()) {
                throw new ConflictException("This report was settled already", "CASE_CLOSED");
            }
            Booking fresh = bookings.findById(current.bookingId()).orElseThrow();
            BookingOccurrence occurrence = fresh.occurrence(current.occurrenceId());
            Outcome outcome = decision.outcome();
            checkAllowed(current, outcome);
            Instant now = clock.instant();
            String note = note(decision, outcome);
            BigDecimal amount;
            RefundDestination to = null;
            switch (outcome) {
                case REFUND -> {
                    to = decision.refundTo() == null ? current.refundTo() : decision.refundTo();
                    amount = refund(current, fresh, occurrence, decision.amount(), to, now);
                }
                case CREDITS -> amount = credit(current, money(decision.amount(), "amount", policy.maxCredits()),
                        Words.say("support.moneyCreditsYourReport"), now);
                case REPEAT_VISIT -> amount = credit(current, SupportEligibility.visitValue(occurrence), Words.say("support.repeatVisit"), now);
                case DAMAGE_COVER -> {
                    BigDecimal left = eligibility.damageLeft(fresh, cases.findByBooking(fresh.id()));
                    BigDecimal asked = decision.amount() == null ? current.claimAmount().min(left)
                            : money(decision.amount(), "amount", left);
                    amount = credit(current, asked, Words.say("support.damageCover"), now);
                }
                default -> amount = BigDecimal.ZERO.setScale(2);
            }
            Resolution resolution = new Resolution(outcome, amount, to, note, now,
                    admin == null ? null : admin.accountId());
            return cases.save(current.resolve(resolution));
        });
    }

    private BigDecimal refund(SupportCase current, Booking booking, BookingOccurrence occurrence, BigDecimal asked,
                              RefundDestination to, Instant now) {
        // An extended visit has a payment for the extra time too: the refund can cover both.
        BigDecimal refundable = refunds.refundable(booking.id(), occurrence.id()).stream()
                .map(PaymentRecord::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (refundable.signum() == 0) {
            throw new ConflictException("This visit has been refunded already. Give Money credits instead.",
                    "ALREADY_REFUNDED");
        }
        BigDecimal amount = asked == null ? refundable : money(asked, "amount", refundable);
        if (current.kind() == SupportKind.NO_SHOW && occurrence.status() == OccurrenceStatus.CONFIRMED
                && occurrence.visitStatus() == VisitStatus.SCHEDULED) {
            bookings.save(booking.cancel(List.of(occurrence.id())));
        }
        return refunds.refundUpTo(booking.id(), occurrence, amount, now, to, current.customerId(),
                Words.say("support.refundAfterYourReport"));
    }

    private BigDecimal credit(SupportCase current, BigDecimal amount, String note, Instant now) {
        if (amount.signum() <= 0) {
            throw ValidationException.field("amount", "Enter an amount of more than ₹0");
        }
        ledger.record(current.customerId(), List.of(LedgerEntry.credit(current.customerId(), Bucket.CASH,
                EntryType.ADJUSTMENT, amount, "support:" + current.id(), note, now, null)));
        return amount;
    }

    private static void checkAllowed(SupportCase c, Outcome outcome) {
        boolean damage = c.kind() == SupportKind.DAMAGE;
        boolean allowed = switch (outcome) {
            case DAMAGE_COVER -> damage;
            case REFUND, CREDITS, REPEAT_VISIT -> !damage;
            case NONE -> true;
        };
        if (!allowed) {
            throw ValidationException.field("outcome", damage
                    ? "A damage claim is paid from the damage cover or turned down"
                    : "Damage cover is only for damage claims");
        }
    }

    private static String note(SupportService.Decision decision, Outcome outcome) {
        String note = decision.note() == null ? "" : decision.note().strip();
        if (note.length() > SupportService.MAX_DESCRIPTION) {
            throw ValidationException.field("note", "Keep the note to " + SupportService.MAX_DESCRIPTION + " characters");
        }
        if (outcome == Outcome.NONE && note.isEmpty()) {
            throw ValidationException.field("note", "Tell the customer why it was turned down");
        }
        return note.isEmpty() ? null : note;
    }

    /** At least ₹1 and at most {@code most}, to the paisa. */
    static BigDecimal money(BigDecimal amount, String field, BigDecimal most) {
        if (amount == null || amount.compareTo(BigDecimal.ONE) < 0) {
            throw ValidationException.field(field, "Enter an amount of ₹1 or more");
        }
        if (amount.compareTo(most) > 0) {
            throw ValidationException.field(field, "Enter at most " + Labels.rupees(most));
        }
        return amount.setScale(2, RoundingMode.DOWN);
    }
}
