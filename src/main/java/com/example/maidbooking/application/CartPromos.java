package com.example.maidbooking.application;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.promo.Coupon;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Coupons and the Pass on a cart: which visits each pays for, and what the checkout says about them. The quote
 * shows a code or Pass that can't be used as a note; checkout refuses it as a form error.
 */
final class CartPromos {

    /** The offer for each visit (null where none), and what the checkout shows about them. */
    record Promos(List<CartBilling.Offer> offers, CartService.PromoView view) {
    }

    private final PromoService promos;
    private final RuleBook rules;

    CartPromos(PromoService promos, RuleBook rules) {
        this.promos = promos;
        this.rules = rules;
    }

    /**
     * The coupon and Pass for each of {@code visits} visits. The Pass pays from the first visit for as many as it
     * has left; otherwise a coupon takes money off the first. When booking ({@code strict}), a coupon or Pass that
     * can't be used is a form error ({@code coupon}, {@code usePass}) instead of a note on the bill.
     */
    Promos promos(Principal me, Cart cart, String coupon, Boolean usePass, int visits, boolean strict) {
        BigDecimal itemTotal = cart.itemTotal();
        List<CartBilling.Offer> offers = new ArrayList<>(Collections.nCopies(visits, (CartBilling.Offer) null));
        boolean customer = me != null && me.is(Role.CUSTOMER);
        boolean wantsPass = Boolean.TRUE.equals(usePass);
        String wantsCoupon = coupon == null || coupon.isBlank() ? null : coupon.strip().toUpperCase(Locale.ROOT);

        CartService.PassLine passLine = null;
        boolean passApplied = false;
        if (customer) {
            Optional<PromoService.ActivePass> active = promos.activePass(me.accountId());
            String problem = null;
            if (active.isPresent()) {
                PromoService.ActivePass pass = active.get();
                boolean fits = cart.totalMinutes() <= pass.pass().maxMinutes();
                if (wantsPass && fits) {
                    for (int i = 0; i < Math.min(visits, pass.visitsLeft()); i++) {
                        offers.set(i, new CartBilling.Offer(Discount.Kind.PASS, pass.pass().id(),
                                Words.say("cart.bill.pass"), itemTotal));
                    }
                    passApplied = true;
                } else if (wantsPass) {
                    problem = Words.say("cart.pass.tooLong", "most", Labels.minutes(pass.pass().maxMinutes()),
                            "minutes", Labels.minutes(cart.totalMinutes()));
                }
                passLine = new CartService.PassLine(true, passApplied, Words.say("cart.pass.yours"),
                        Words.say("cart.pass.yours.caption", "visits", Labels.plural(pass.visitsLeft(), "visit", "visits"),
                                "most", Labels.minutes(pass.pass().maxMinutes())), problem);
            } else {
                if (wantsPass) {
                    problem = Words.say("cart.pass.none");
                }
                var terms = rules.current().pass();
                passLine = terms.enabled() || problem != null
                        ? new CartService.PassLine(false, false, Words.say("cart.pass.get"),
                                Words.say("cart.pass.get.caption", "visits", terms.visits(),
                                        "price", Labels.rupees(terms.price())), problem)
                        : null;
            }
            if (strict && problem != null) {
                throw ValidationException.field("usePass", problem);
            }
        } else if (strict && wantsPass) {
            throw ValidationException.field("usePass", Words.say("cart.pass.signIn"));
        }

        String applied = null;
        String note = null;
        String couponProblem = null;
        if (wantsCoupon != null) {
            if (passApplied) {
                couponProblem = Words.say("cart.coupon.notWithPass");
            } else {
                PromoService.Result check = promos.check(customer ? me : null, wantsCoupon, itemTotal);
                if (check.use() != null) {
                    Coupon used = check.use().coupon();
                    offers.set(0, new CartBilling.Offer(Discount.Kind.COUPON, used.code(),
                            Words.say("cart.bill.coupon", "code", used.code()), check.use().off()));
                    applied = used.code();
                    note = used.title();
                } else {
                    couponProblem = check.problem();
                }
            }
            if (strict && couponProblem != null) {
                throw ValidationException.field("coupon", couponProblem);
            }
        }
        return new Promos(offers, new CartService.PromoView(applied, note, couponProblem, passLine));
    }
}
