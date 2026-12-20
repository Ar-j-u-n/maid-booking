package com.example.maidbooking.domain.wallet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * An account's balance at one moment, worked out from its ledger. Never stored.
 *
 * <p>Bonus is kept as lots, one per bonus credit, each with its own expiry. Spending takes from the lot that
 * expires first; whatever is left in a lot when it expires is gone ({@code expired}). Cash has no expiry.
 *
 * @param nextExpiry the bonus that expires soonest and when, or null if none will
 * @param entries    every entry, newest first
 */
public record Wallet(String accountId, BigDecimal cash, BigDecimal bonus, BigDecimal expired, Expiry nextExpiry,
                     List<LedgerEntry> entries) {

    public record Expiry(BigDecimal amount, Instant at) {
    }

    /** How a payment would be paid: bonus first (up to the cap), then cash. */
    public record Split(BigDecimal bonus, BigDecimal cash) {
    }

    /** Oldest first; within one instant credits come before debits, since a debit can only spend what is there. */
    private static final Comparator<LedgerEntry> CHRONOLOGICAL = Comparator.comparing(LedgerEntry::createdAt)
            .thenComparing(entry -> entry.isCredit() ? 0 : 1)
            .thenComparing(LedgerEntry::id);

    public BigDecimal total() {
        return cash.add(bonus);
    }

    public static Wallet of(String accountId, List<LedgerEntry> entries, Instant now) {
        List<LedgerEntry> ordered = entries.stream().sorted(CHRONOLOGICAL).toList();
        BigDecimal cash = zero();
        BigDecimal expired = zero();
        List<Lot> lots = new ArrayList<>();
        for (LedgerEntry entry : ordered) {
            expired = expired.add(expire(lots, entry.createdAt()));
            if (entry.bucket() == Bucket.CASH) {
                cash = cash.add(entry.amount());
            } else if (entry.isCredit()) {
                lots.add(new Lot(entry.amount(), entry.expiresAt() == null ? Instant.MAX : entry.expiresAt()));
            } else {
                spend(lots, entry.amount().negate());
            }
        }
        expired = expired.add(expire(lots, now));
        BigDecimal bonus = lots.stream().map(Lot::left).reduce(zero(), BigDecimal::add);
        Expiry next = lots.stream()
                .filter(lot -> lot.left.signum() > 0 && !lot.expiresAt.equals(Instant.MAX))
                .min(Comparator.comparing(Lot::expiresAt))
                .map(first -> new Expiry(lots.stream().filter(lot -> lot.expiresAt.equals(first.expiresAt))
                        .map(Lot::left).reduce(zero(), BigDecimal::add), first.expiresAt))
                .orElse(null);
        List<LedgerEntry> newestFirst = new ArrayList<>(ordered);
        java.util.Collections.reverse(newestFirst);
        return new Wallet(accountId, cash, bonus, expired, next, List.copyOf(newestFirst));
    }

    /**
     * How {@code amount} would be paid, taking at most {@code bonusCap} from bonus; null if the balance can't
     * cover it.
     */
    public Split split(BigDecimal amount, BigDecimal bonusCap) {
        BigDecimal fromBonus = bonus.min(bonusCap).min(amount).max(zero());
        BigDecimal fromCash = amount.subtract(fromBonus);
        return fromCash.compareTo(cash) > 0 ? null : new Split(fromBonus, fromCash);
    }

    /** Takes from the lots that expire soonest. */
    private static void spend(List<Lot> lots, BigDecimal amount) {
        BigDecimal left = amount;
        lots.sort(Comparator.comparing(Lot::expiresAt));
        for (Lot lot : lots) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal taken = lot.left.min(left);
            lot.left = lot.left.subtract(taken);
            left = left.subtract(taken);
        }
    }

    /** Empties the lots that have expired by {@code at}; returns how much was lost. */
    private static BigDecimal expire(List<Lot> lots, Instant at) {
        BigDecimal lost = zero();
        for (Lot lot : lots) {
            if (!lot.expiresAt.isAfter(at) && lot.left.signum() > 0) {
                lost = lost.add(lot.left);
                lot.left = zero();
            }
        }
        return lost;
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }

    private static final class Lot {
        private BigDecimal left;
        private final Instant expiresAt;

        private Lot(BigDecimal left, Instant expiresAt) {
            this.left = left;
            this.expiresAt = expiresAt;
        }

        BigDecimal left() {
            return left;
        }

        Instant expiresAt() {
            return expiresAt;
        }
    }
}
