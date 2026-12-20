package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * The in-app balance ("Money" in the apps). Two buckets: cash (top-ups, refunds), which never expires, and
 * bonus (top-up bonus, referral rewards), which expires and is spent first.
 *
 * @param topUpOptions         suggested top-ups, in rupees
 * @param minTopUp             smallest top-up; {@code maxTopUp} the largest
 * @param topUpBonusPercent    extra bonus on a top-up of at least {@code bonusMinTopUp}
 * @param bonusExpiryDays      how long a top-up bonus (and a refund of bonus) can be spent
 * @param bonusMaxSharePercent the most of one payment that bonus may cover; cash pays the rest
 * @param referrerReward       bonus for the customer who referred, once their friend's first visit is done
 * @param refereeReward        bonus for the friend, when they use the code
 * @param referralExpiryDays   how long either referral bonus can be spent
 */
public record WalletRules(List<Integer> topUpOptions, int minTopUp, int maxTopUp, int topUpBonusPercent,
                          int bonusMinTopUp, int bonusExpiryDays, int bonusMaxSharePercent,
                          int referrerReward, int refereeReward, int referralExpiryDays) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public WalletRules {
        topUpOptions = topUpOptions == null ? List.of() : List.copyOf(topUpOptions);
        if (minTopUp < 1 || maxTopUp < minTopUp || maxTopUp > 50_000) {
            throw new ValidationException("Top-ups must be from ₹1 up to at most ₹50,000, the smallest first");
        }
        for (int option : topUpOptions) {
            if (option < minTopUp || option > maxTopUp) {
                throw new ValidationException("Suggested top-ups must be between the smallest and largest top-up");
            }
        }
        if (topUpBonusPercent < 0 || topUpBonusPercent > 50) {
            throw new ValidationException("The top-up bonus must be 0 to 50%");
        }
        if (bonusMinTopUp < 0 || bonusExpiryDays < 1 || referralExpiryDays < 1) {
            throw new ValidationException("Bonus thresholds can't be negative and bonuses must last at least a day");
        }
        if (bonusMaxSharePercent < 0 || bonusMaxSharePercent > 100) {
            throw new ValidationException("Bonus can cover 0 to 100% of a payment");
        }
        if (referrerReward < 0 || refereeReward < 0 || referrerReward > 2_000 || refereeReward > 2_000) {
            throw new ValidationException("Referral rewards must be ₹0 to ₹2,000");
        }
    }

    /** Version 1: Pronto-like numbers. */
    public static WalletRules standard() {
        return new WalletRules(List.of(250, 500, 1000), 100, 10_000, 5, 250, 15, 100, 100, 50, 30);
    }

    /** A top-up must be whole rupees within the limits. */
    public BigDecimal checkTopUp(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0) {
            throw ValidationException.field("amount", "Add whole rupees");
        }
        if (amount.compareTo(BigDecimal.valueOf(minTopUp)) < 0 || amount.compareTo(BigDecimal.valueOf(maxTopUp)) > 0) {
            throw ValidationException.field("amount", "Add ₹" + minTopUp + " to ₹" + maxTopUp);
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    /** The bonus a top-up earns (zero below {@code bonusMinTopUp}), to the paisa, half up. */
    public BigDecimal bonusFor(BigDecimal topUp) {
        if (topUpBonusPercent == 0 || topUp.compareTo(BigDecimal.valueOf(bonusMinTopUp)) < 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return topUp.multiply(BigDecimal.valueOf(topUpBonusPercent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    /** The most bonus that may go towards a payment of {@code amount}, to the paisa, rounded down. */
    public BigDecimal bonusCap(BigDecimal amount) {
        return amount.multiply(BigDecimal.valueOf(bonusMaxSharePercent)).divide(HUNDRED, 2, RoundingMode.DOWN);
    }
}
