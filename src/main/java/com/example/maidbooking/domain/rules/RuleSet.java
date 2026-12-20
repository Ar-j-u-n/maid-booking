package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Every number and window the business runs on, as one version. A new version takes effect at
 * {@code effectiveFrom}; versions are never edited. A booking keeps the version it was sold under, so a
 * later change never alters what a customer already bought.
 */
public record RuleSet(int version, Instant effectiveFrom, Instant createdAt, String createdBy, String note,
                      PricingRules pricing, SlotRules slots, CancellationRules cancellation, PartnerRules partner,
                      WalletRules wallet, PassRules pass) {

    public RuleSet {
        if (version < 1) {
            throw new ValidationException("Rule versions start at 1");
        }
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        Objects.requireNonNull(createdAt, "createdAt");
        if (pricing == null || slots == null || cancellation == null || partner == null) {
            throw new ValidationException("pricing, slots, cancellation and partner rules are all required");
        }
        // Versions stored before the balance existed read with the starting wallet rules.
        wallet = wallet == null ? WalletRules.standard() : wallet;
        // Versions stored before the Pass existed read with the starting Pass.
        pass = pass == null ? PassRules.standard() : pass;
        note = note == null ? "" : note.strip();
        if (note.length() > 280) {
            throw new ValidationException("The note must be 280 characters or fewer");
        }
    }

    public RuleSet(int version, Instant effectiveFrom, Instant createdAt, String createdBy, String note,
                   PricingRules pricing, SlotRules slots, CancellationRules cancellation, PartnerRules partner,
                   WalletRules wallet) {
        this(version, effectiveFrom, createdAt, createdBy, note, pricing, slots, cancellation, partner, wallet, null);
    }

    public RuleSet(int version, Instant effectiveFrom, Instant createdAt, String createdBy, String note,
                   PricingRules pricing, SlotRules slots, CancellationRules cancellation, PartnerRules partner) {
        this(version, effectiveFrom, createdAt, createdBy, note, pricing, slots, cancellation, partner, null);
    }

    /** The same rules as a new version. */
    public RuleSet asVersion(int version, Instant effectiveFrom, Instant createdAt, String createdBy, String note) {
        return new RuleSet(version, effectiveFrom, createdAt, createdBy, note, pricing, slots, cancellation, partner,
                wallet, pass);
    }

    /** Version 1, from the values the service has always used, plus a weekend-morning surcharge. */
    public static RuleSet standard(int minLeadMinutes, int fullRefundHours, int partialRefundHours,
                                   int partialRefundPercent, int commissionPercent) {
        PricingRules pricing = new PricingRules(List.of(30, 60, 90, 120), 5,
                List.of(new Surcharge("Weekend morning", Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                        LocalTime.of(8, 0), LocalTime.of(11, 0), BigDecimal.valueOf(20))),
                List.of(20, 30, 50), 500);
        SlotRules slots = new SlotRules(LocalTime.of(7, 0), LocalTime.of(21, 0), 60, minLeadMinutes, 7, 30);
        CancellationRules cancellation = new CancellationRules(List.of(
                new RefundTier(fullRefundHours, 100), new RefundTier(partialRefundHours, partialRefundPercent)));
        return new RuleSet(1, Instant.EPOCH, Instant.EPOCH, "system", "Starting rules", pricing, slots, cancellation,
                new PartnerRules(commissionPercent), WalletRules.standard(), PassRules.standard());
    }

    public static RuleSet standard() {
        return standard(30, 24, 2, 50, 20);
    }
}
