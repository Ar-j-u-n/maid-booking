package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.Surcharge;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

/**
 * The bill for one visit: the tasks' prices for the city, plus the professional service fee, plus the busy-time
 * surcharge for a start in a busy window, less any coupon or Pass, plus GST on all of that, plus the tip and any
 * boost. No state beyond the market's time zone, so it is the same sum for the quote and for checkout.
 */
final class CartBilling {

    /**
     * {@code boost}: 0, or the rule set's boost; like the tip, no GST and no commission. {@code off}: what the
     * {@code offer} took off the services, before GST; {@code discount}: how much lower that made the total.
     */
    record Bill(BigDecimal itemTotal, BigDecimal mrpTotal, BigDecimal fee, Optional<Surcharge> surcharge,
                BigDecimal surchargeAmount, BigDecimal gst, BigDecimal tip, BigDecimal boost,
                BigDecimal total, Offer offer, BigDecimal off, BigDecimal discount) {

        Discount discountRecord() {
            return offer == null || discount.signum() == 0 ? null
                    : new Discount(offer.kind(), offer.ref(), offer.label(), discount);
        }
    }

    /** A coupon or the Pass, for one visit: {@code off} comes off its services, before GST. */
    record Offer(Discount.Kind kind, String ref, String label, BigDecimal off) {
    }

    private final ZoneId zone;

    CartBilling(ZoneId zone) {
        this.zone = zone;
    }

    /**
     * The bill for a visit starting at {@code start} (null: not known yet, so no busy-time surcharge), with what
     * {@code offer} takes off the services (null for none). The discount never makes the visit free: GST and the
     * fee are still paid, and at least ₹1 is.
     */
    Bill bill(Cart cart, Instant start, BigDecimal tip, boolean boosted, PricingRules pricing, Offer offer) {
        BigDecimal itemTotal = cart.itemTotal();
        BigDecimal mrpTotal = cart.mrpTotal();
        BigDecimal fee = pricing.serviceFee();
        // Instant and scheduled alike: a visit starting at a busy time costs the surcharge.
        Optional<Surcharge> surcharge = start == null ? Optional.empty() : pricing.surchargeFor(start, zone);
        BigDecimal surchargeAmount = surcharge.map(Surcharge::amount).orElse(BigDecimal.ZERO.setScale(2));
        BigDecimal before = itemTotal.add(fee).add(surchargeAmount);
        BigDecimal off = offer == null ? BigDecimal.ZERO.setScale(2)
                : offer.off().min(itemTotal).min(before.subtract(BigDecimal.ONE)).max(BigDecimal.ZERO).setScale(2);
        BigDecimal taxable = before.subtract(off);
        BigDecimal gst = pricing.gstOn(taxable);
        BigDecimal discount = off.add(pricing.gstOn(before).subtract(gst));
        BigDecimal checkedTip = pricing.checkTip(tip);
        BigDecimal boost = boosted ? pricing.boost() : BigDecimal.ZERO.setScale(2);
        return new Bill(itemTotal, mrpTotal, fee, surcharge, surchargeAmount, gst, checkedTip, boost,
                taxable.add(gst).add(checkedTip).add(boost), off.signum() > 0 ? offer : null, off, discount);
    }
}
