package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.cancellation.CancellationPolicy;
import com.example.maidbooking.domain.cancellation.RefundResult;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Refunds by notice given: the first tier (most notice first) whose {@code hoursBefore} the notice reaches
 * sets the percentage of the visit refunded; with less notice than every tier, nothing. A tip is always
 * refunded in full: the visit it was for won't happen.
 */
public record CancellationRules(List<RefundTier> tiers) implements CancellationPolicy {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public CancellationRules {
        if (tiers == null) {
            tiers = List.of();
        }
        tiers = tiers.stream().sorted(Comparator.comparingInt(RefundTier::hoursBefore).reversed()).toList();
        for (int i = 1; i < tiers.size(); i++) {
            if (tiers.get(i).hoursBefore() == tiers.get(i - 1).hoursBefore()) {
                throw new ValidationException("Two refund tiers have the same notice");
            }
            if (tiers.get(i).refundPercent() > tiers.get(i - 1).refundPercent()) {
                throw new ValidationException("Less notice can't refund more");
            }
        }
    }

    /** The refund percentage for this much notice. */
    public int percentFor(Duration notice) {
        return tiers.stream()
                .filter(tier -> notice.compareTo(Duration.ofHours(tier.hoursBefore())) >= 0)
                .findFirst()
                .map(RefundTier::refundPercent)
                .orElse(0);
    }

    @Override
    public RefundResult evaluate(BookingOccurrence occurrence, BigDecimal amountPaid, Instant cancelledAt) {
        if (amountPaid.signum() <= 0) {
            return RefundResult.notPaid(occurrence.id());
        }
        int percent = percentFor(Duration.between(cancelledAt, occurrence.slot().start()));
        BigDecimal refund = refund(amountPaid, occurrence.uncommissioned(), percent);
        String reason = percent == 100 ? "FULL_REFUND"
                : percent > 0 ? "PARTIAL_REFUND_" + percent + "_PERCENT" : "NO_REFUND_LATE_CANCELLATION";
        return new RefundResult(occurrence.id(), amountPaid, refund, reason);
    }

    /** The refund steps for a visit starting at {@code start} that costs {@code amount}, tip included. */
    public List<RefundStep> schedule(Instant start, BigDecimal amount, BigDecimal tip) {
        List<RefundStep> steps = new ArrayList<>();
        for (RefundTier tier : tiers) {
            steps.add(new RefundStep(start.minus(Duration.ofHours(tier.hoursBefore())), tier.refundPercent(),
                    refund(amount, tip, tier.refundPercent())));
        }
        return steps;
    }

    /** One sentence for checkout and the cancel sheet. */
    public String summary() {
        if (tiers.isEmpty() || tiers.get(0).refundPercent() == 0) {
            return "Visits can't be refunded once booked. Tips and boosts are always refunded.";
        }
        StringBuilder text = new StringBuilder();
        for (RefundTier tier : tiers) {
            text.append(text.isEmpty() ? "" : ", ")
                    .append(tier.refundPercent() == 100 ? "Full refund" : tier.refundPercent() + "% refund")
                    .append(tier.hoursBefore() == 0 ? " until the visit starts"
                            : " up to " + hours(tier.hoursBefore()) + " before the visit");
        }
        boolean lastIsZeroHours = tiers.get(tiers.size() - 1).hoursBefore() == 0;
        text.append(lastIsZeroHours ? "." : ", then no refund.");
        return text.append(" Tips and boosts are always refunded.").toString();
    }

    private static String hours(int hours) {
        return hours == 1 ? "1 hour" : hours + " hours";
    }

    /** {@code tip}: the part refunded in full whatever the notice (the tip and any boost). */
    private static BigDecimal refund(BigDecimal amount, BigDecimal tip, int percent) {
        BigDecimal tipPart = tip == null ? BigDecimal.ZERO : tip.min(amount);
        BigDecimal visitPart = amount.subtract(tipPart);
        return visitPart.multiply(BigDecimal.valueOf(percent)).divide(HUNDRED, 2, RoundingMode.HALF_UP).add(tipPart)
                .setScale(2, RoundingMode.HALF_UP);
    }
}
