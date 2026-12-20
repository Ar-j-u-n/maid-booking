package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Wallet;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The balance ("Money" in the apps): {@code cash} never expires; {@code bonus} is spent first and expires
 * ({@code nextExpiry} is the soonest). {@code entries} are the latest movements, newest first, credits positive.
 * {@code rules} are the top-up options and limits in force.
 */
public record WalletResponse(String accountId, BigDecimal total, BigDecimal cash, BigDecimal bonus, BigDecimal expired,
                             Expiry nextExpiry, List<Entry> entries, WalletRules rules) {

    public record Expiry(BigDecimal amount, Instant at) {
    }

    public record Entry(String id, Bucket bucket, EntryType type, BigDecimal amount, String note, Instant createdAt,
                        Instant expiresAt) {

        static Entry from(LedgerEntry entry) {
            return new Entry(entry.id(), entry.bucket(), entry.type(), entry.amount(), entry.note(), entry.createdAt(),
                    entry.expiresAt());
        }
    }

    private static final int LATEST = 50;

    public static WalletResponse from(Wallet wallet, WalletRules rules) {
        return new WalletResponse(wallet.accountId(), wallet.total(), wallet.cash(), wallet.bonus(), wallet.expired(),
                wallet.nextExpiry() == null ? null : new Expiry(wallet.nextExpiry().amount(), wallet.nextExpiry().at()),
                wallet.entries().stream().limit(LATEST).map(Entry::from).toList(), rules);
    }
}
