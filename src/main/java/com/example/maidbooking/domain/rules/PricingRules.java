package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * How a visit is priced. The professional's rate for the service (per hour) times the visit's length, plus
 * the largest {@link Surcharge} for its start time (they don't stack), plus an optional tip. Every price
 * includes GST at {@code gstPercent}.
 *
 * @param durationsMinutes visit lengths customers can choose, shortest first
 * @param tipOptions       the suggested tips, in rupees
 * @param maxTip           the largest tip accepted, in rupees
 * @param serviceFee       the professional service fee on every cart booking, in rupees ({@value #DEFAULT_SERVICE_FEE}
 *                         when left out, as in versions published before it existed)
 * @param boost            what a customer adds, in rupees, to ask professionals outside their usual hours when
 *                         nobody is free otherwise ({@value #DEFAULT_BOOST} when left out; 0 turns boosts off). No
 *                         GST and no commission: like a tip, it all goes to the professional
 */
public record PricingRules(List<Integer> durationsMinutes, int gstPercent, List<Surcharge> surcharges,
                           List<Integer> tipOptions, int maxTip, BigDecimal serviceFee, BigDecimal boost) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    public static final int DEFAULT_SERVICE_FEE = 5;
    public static final int DEFAULT_BOOST = 100;

    public PricingRules {
        if (durationsMinutes == null || durationsMinutes.isEmpty()) {
            throw new ValidationException("At least one visit length is needed");
        }
        durationsMinutes = durationsMinutes.stream().distinct().sorted().toList();
        for (int minutes : durationsMinutes) {
            if (minutes < 30 || minutes > 480 || minutes % 30 != 0) {
                throw new ValidationException("Visit lengths must be 30 to 480 minutes, in steps of 30: " + minutes);
            }
        }
        if (gstPercent < 0 || gstPercent > 28) {
            throw new ValidationException("GST must be 0 to 28%");
        }
        surcharges = surcharges == null ? List.of() : List.copyOf(surcharges);
        if (maxTip < 0 || maxTip > 2000) {
            throw new ValidationException("The largest tip must be ₹0 to ₹2,000");
        }
        tipOptions = tipOptions == null ? List.of() : tipOptions.stream().distinct().sorted().toList();
        for (int tip : tipOptions) {
            if (tip <= 0 || tip > maxTip) {
                throw new ValidationException("Suggested tips must be ₹1 to the largest tip (₹" + maxTip + ")");
            }
        }
        serviceFee = serviceFee == null ? BigDecimal.valueOf(DEFAULT_SERVICE_FEE) : serviceFee;
        if (serviceFee.signum() < 0 || serviceFee.compareTo(BigDecimal.valueOf(500)) > 0) {
            throw new ValidationException("The professional service fee must be ₹0 to ₹500");
        }
        serviceFee = serviceFee.setScale(2, RoundingMode.HALF_UP);
        boost = boost == null ? BigDecimal.valueOf(DEFAULT_BOOST) : boost;
        if (boost.signum() < 0 || boost.compareTo(BigDecimal.valueOf(1000)) > 0
                || boost.stripTrailingZeros().scale() > 0) {
            throw new ValidationException("The boost must be whole rupees from ₹0 to ₹1,000");
        }
        boost = boost.setScale(2, RoundingMode.HALF_UP);
    }

    /** Rules with the standard boost. */
    public PricingRules(List<Integer> durationsMinutes, int gstPercent, List<Surcharge> surcharges,
                        List<Integer> tipOptions, int maxTip, BigDecimal serviceFee) {
        this(durationsMinutes, gstPercent, surcharges, tipOptions, maxTip, serviceFee, null);
    }

    /** Rules with the standard service fee and boost. */
    public PricingRules(List<Integer> durationsMinutes, int gstPercent, List<Surcharge> surcharges,
                        List<Integer> tipOptions, int maxTip) {
        this(durationsMinutes, gstPercent, surcharges, tipOptions, maxTip, null, null);
    }

    public boolean boostsOn() {
        return boost.signum() > 0;
    }

    /** GST at {@code gstPercent} on an amount that doesn't include it yet, to the paisa, half up. */
    public BigDecimal gstOn(BigDecimal amount) {
        return amount.multiply(BigDecimal.valueOf(gstPercent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    public boolean allows(Duration length) {
        return length.toSeconds() % 60 == 0 && durationsMinutes.contains((int) length.toMinutes());
    }

    public void checkDuration(Duration length) {
        if (!allows(length)) {
            throw new ValidationException("Visits can be " + durationsMinutes + " minutes long, not "
                    + length.toMinutes());
        }
    }

    /** A tip of 0 or more whole rupees, up to {@code maxTip}; null means none. */
    public BigDecimal checkTip(BigDecimal tip) {
        if (tip == null || tip.signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (tip.signum() < 0 || tip.stripTrailingZeros().scale() > 0 || tip.compareTo(BigDecimal.valueOf(maxTip)) > 0) {
            throw ValidationException.field("tip", "A tip is whole rupees from 0 to " + maxTip);
        }
        return tip.setScale(2, RoundingMode.HALF_UP);
    }

    /** The busy-time surcharge for a visit starting then, if any: the largest that applies. */
    public Optional<Surcharge> surchargeFor(java.time.Instant start, ZoneId zone) {
        var local = start.atZone(zone).toLocalDateTime();
        return surcharges.stream().filter(s -> s.appliesTo(local)).max(Comparator.comparing(Surcharge::amount));
    }

    /** The price of one visit in {@code slot}. Doesn't check the length or tip: see the check methods. */
    public PriceBreakdown price(Pricing pricing, Skill service, TimeSlot slot, ZoneId zone, BigDecimal tip) {
        BigDecimal visit = pricing.priceFor(service, slot);
        Optional<Surcharge> busy = surchargeFor(slot.start(), zone);
        BigDecimal surcharge = busy.map(Surcharge::amount).orElse(BigDecimal.ZERO.setScale(2));
        BigDecimal tipped = tip == null ? BigDecimal.ZERO.setScale(2) : tip.setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxed = visit.add(surcharge);
        BigDecimal gst = taxed.multiply(BigDecimal.valueOf(gstPercent))
                .divide(HUNDRED.add(BigDecimal.valueOf(gstPercent)), 2, RoundingMode.HALF_UP);
        return new PriceBreakdown(visit, surcharge, busy.map(Surcharge::label).orElse(null), tipped,
                taxed.add(tipped), gstPercent, gst);
    }
}
