package com.example.maidbooking.domain.wallet;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One movement of money in an account's balance. Entries are only ever added, never changed: the balance is
 * the sum of them. {@code reference} is unique per account and names what caused the entry (a top-up's key, a
 * payment, a refund), so the same event can never be recorded twice.
 *
 * @param amount    positive for a credit, negative for a debit, in rupees to the paisa
 * @param expiresAt when a bonus credit stops being spendable; null for cash, debits and bonus that never expires
 */
public record LedgerEntry(String id, String accountId, Bucket bucket, EntryType type, BigDecimal amount,
                          String reference, String note, Instant createdAt, Instant expiresAt) {

    public LedgerEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bucket, "bucket");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(createdAt, "createdAt");
        if (accountId == null || accountId.isBlank() || reference == null || reference.isBlank()) {
            throw new ValidationException("An entry needs an account and a reference");
        }
        if (amount == null || amount.signum() == 0) {
            throw new ValidationException("An entry moves some money");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        if (expiresAt != null && (bucket != Bucket.BONUS || amount.signum() < 0)) {
            throw new ValidationException("Only bonus credits expire");
        }
        note = note == null ? "" : note.strip();
    }

    public static LedgerEntry credit(String accountId, Bucket bucket, EntryType type, BigDecimal amount,
                                     String reference, String note, Instant now, Instant expiresAt) {
        return new LedgerEntry(UUID.randomUUID().toString(), accountId, bucket, type, amount.abs(), reference, note,
                now, expiresAt);
    }

    public static LedgerEntry debit(String accountId, Bucket bucket, EntryType type, BigDecimal amount,
                                    String reference, String note, Instant now) {
        return new LedgerEntry(UUID.randomUUID().toString(), accountId, bucket, type, amount.abs().negate(), reference,
                note, now, null);
    }

    public boolean isCredit() {
        return amount.signum() > 0;
    }
}
