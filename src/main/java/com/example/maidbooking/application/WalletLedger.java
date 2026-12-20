package com.example.maidbooking.application;

import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Wallet;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Moves money in and out of an account's balance. Every move is a set of ledger entries saved together, under
 * the account's lock, with references that make a repeat a no-op: paying twice with one key, or refunding a
 * payment twice, records nothing the second time.
 */
public final class WalletLedger {

    /** What paying from the balance did: approved with its split, or declined with the reason. */
    public record Debit(Wallet.Split split, String declineReason) {
        public boolean approved() {
            return split != null;
        }
    }

    private final LedgerRepository entries;
    private final RuleBook rules;
    private final MaidLockManager locks;
    private final Clock clock;

    public WalletLedger(LedgerRepository entries, RuleBook rules, MaidLockManager locks, Clock clock) {
        this.entries = entries;
        this.rules = rules;
        this.locks = locks;
        this.clock = clock;
    }

    public Wallet wallet(String accountId) {
        return Wallet.of(accountId, entries.findByAccount(accountId), clock.instant());
    }

    /**
     * Pays {@code amount} from the balance: bonus first, up to the rules' share, then cash. Paying again with
     * the same {@code paymentKey} returns the first split without taking anything more.
     */
    public Debit pay(String accountId, BigDecimal amount, String paymentKey) {
        return locked(accountId, () -> {
            Optional<Wallet.Split> earlier = paid(accountId, paymentKey);
            if (earlier.isPresent()) {
                return new Debit(earlier.get(), null);
            }
            Instant now = clock.instant();
            Wallet wallet = wallet(accountId);
            Wallet.Split split = wallet.split(amount, walletRules().bonusCap(amount));
            if (split == null) {
                return new Debit(null, Words.say("money.notEnough",
                        "available", wallet.total().toPlainString(), "amount", amount.toPlainString()));
            }
            List<LedgerEntry> moves = new ArrayList<>();
            if (split.bonus().signum() > 0) {
                moves.add(LedgerEntry.debit(accountId, Bucket.BONUS, EntryType.PAYMENT, split.bonus(),
                        "pay-bonus:" + paymentKey, "Paid for a booking", now));
            }
            if (split.cash().signum() > 0) {
                moves.add(LedgerEntry.debit(accountId, Bucket.CASH, EntryType.PAYMENT, split.cash(),
                        "pay:" + paymentKey, "Paid for a booking", now));
            }
            entries.append(moves);
            return new Debit(split, null);
        });
    }

    /**
     * Gives back {@code amount} of a payment made from the balance: to cash first, up to what cash paid, the
     * rest as bonus that lasts the rules' bonus period again. Once per {@code refundKey}.
     */
    public void refundPayment(String accountId, BigDecimal amount, String paymentKey, String refundKey) {
        locked(accountId, () -> {
            Wallet.Split paid = paid(accountId, paymentKey).orElse(new Wallet.Split(BigDecimal.ZERO, amount));
            BigDecimal toCash = amount.min(paid.cash());
            BigDecimal toBonus = amount.subtract(toCash);
            Instant now = clock.instant();
            List<LedgerEntry> moves = new ArrayList<>();
            if (toCash.signum() > 0) {
                moves.add(LedgerEntry.credit(accountId, Bucket.CASH, EntryType.REFUND, toCash, "refund:" + refundKey,
                        "Refund for a cancelled visit", now, null));
            }
            if (toBonus.signum() > 0) {
                moves.add(LedgerEntry.credit(accountId, Bucket.BONUS, EntryType.REFUND, toBonus,
                        "refund-bonus:" + refundKey, "Refund for a cancelled visit", now,
                        now.plus(Duration.ofDays(walletRules().bonusExpiryDays()))));
            }
            entries.append(moves);
            return null;
        });
    }

    /** Adds entries (credits, or checked debits) at once; false if they were recorded before. */
    public boolean record(String accountId, List<LedgerEntry> moves) {
        return locked(accountId, () -> {
            Wallet wallet = wallet(accountId);
            BigDecimal cashOut = sum(moves, Bucket.CASH).negate();
            BigDecimal bonusOut = sum(moves, Bucket.BONUS).negate();
            if (cashOut.compareTo(wallet.cash()) > 0 || bonusOut.compareTo(wallet.bonus()) > 0) {
                throw new com.example.maidbooking.domain.shared.ValidationException(
                        "That would take the balance below zero");
            }
            return entries.append(moves);
        });
    }

    public Optional<LedgerEntry> entry(String accountId, String reference) {
        return entries.findByReference(accountId, reference);
    }

    WalletRules walletRules() {
        return rules.current().wallet();
    }

    private Optional<Wallet.Split> paid(String accountId, String paymentKey) {
        Optional<LedgerEntry> cash = entries.findByReference(accountId, "pay:" + paymentKey);
        Optional<LedgerEntry> bonus = entries.findByReference(accountId, "pay-bonus:" + paymentKey);
        if (cash.isEmpty() && bonus.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Wallet.Split(
                bonus.map(e -> e.amount().negate()).orElse(BigDecimal.ZERO.setScale(2)),
                cash.map(e -> e.amount().negate()).orElse(BigDecimal.ZERO.setScale(2))));
    }

    /** Only spending moves are summed: the negative entries of one bucket. */
    private static BigDecimal sum(List<LedgerEntry> moves, Bucket bucket) {
        return moves.stream().filter(m -> m.bucket() == bucket && !m.isCredit()).map(LedgerEntry::amount)
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    private <T> T locked(String accountId, java.util.function.Supplier<T> action) {
        return locks.withLock("wallet:" + accountId, action);
    }
}
