package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.RuleSet;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The bill the checkout shows for a cart: one visit, or every weekly visit when it repeats, with its lines, tips,
 * savings, coupon and Pass, repeats, and whether the professional the customer asked for is free.
 */
final class CartQuotes {

    private final CartReader reader;
    private final CartBilling billing;
    private final CartPromos promos;
    private final CartTimes times;
    private final MaidRepository maids;
    private final RuleBook rules;
    private final ZoneId zone;
    private final CartService.Limits limits;

    CartQuotes(CartReader reader, CartBilling billing, CartPromos promos, CartTimes times, MaidRepository maids,
               RuleBook rules, ZoneId zone, CartService.Limits limits) {
        this.reader = reader;
        this.billing = billing;
        this.promos = promos;
        this.times = times;
        this.maids = maids;
        this.rules = rules;
        this.zone = zone;
        this.limits = limits;
    }

    /**
     * The bill for the cart: one visit, or every weekly visit when it repeats. Something that stops it being booked
     * as it is comes back as {@code problem}; a coupon or Pass that can't be used, in {@code promo}.
     */
    CartService.QuoteView quote(Principal me, CartService.Ask ask) {
        Cart cart = reader.read(ask.city(), ask.items());
        RuleSet current = rules.current();
        PricingRules pricing = current.pricing();
        List<Maid> candidates = reader.candidates(cart);
        CartService.Mode mode = ask.mode() == null ? CartService.Mode.INSTANT : ask.mode();
        boolean boosted = times.quotedReach(cart, candidates, mode, ask.start(), current) == CartTimes.Reach.BOOSTED;
        Instant start = times.visitStart(cart, mode, ask.start(), current);
        int visits = CartRepeats.of(ask.repeat(), false);
        // Weekly needs a picked time: before one is picked it's priced as one visit and asks for a time.
        boolean repeats = visits > 1 && mode == CartService.Mode.SCHEDULED && ask.start() != null;
        if (!repeats) {
            visits = 1;
        }
        CartBilling.Bill full = billing.bill(cart, start, ask.tip(), boosted, pricing, null);
        CartPromos.Promos promo = promos.promos(me, cart, ask.coupon(), ask.usePass(), visits, false);
        List<CartBilling.Bill> bills = new ArrayList<>();
        for (int i = 0; i < visits; i++) {
            bills.add(billing.bill(cart, start, ask.tip(), boosted, pricing, promo.offers().get(i)));
        }
        CartBilling.Bill first = bills.get(0);
        // One visit: an honest invoice, the discount coming off the services before GST. Weekly: one visit's bill
        // as it would be without discounts, the visits, then what coupons and the Pass take off (GST included).
        CartBilling.Bill shown = repeats ? full : first;
        BigDecimal total = bills.stream().map(CartBilling.Bill::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal saved = shown.mrpTotal().subtract(shown.itemTotal()).multiply(BigDecimal.valueOf(visits))
                .add(bills.stream().map(CartBilling.Bill::discount).reduce(BigDecimal.ZERO, BigDecimal::add));

        return new CartService.QuoteView(cart.summary(), itemViews(cart),
                lines(shown, first, bills, promo, repeats, visits, full, pricing),
                new CartService.Total(repeats ? Words.say("cart.total.weekly", "visits", visits) : Words.say("cart.total"),
                        Labels.rupees(total), total.movePointRight(2).longValueExact()),
                saved.signum() > 0 ? Words.say("cart.saved", "amount", Labels.rupees(saved)) : null,
                tips(pricing, repeats),
                about(cart),
                reader.problem(cart, candidates),
                first.boost().signum() > 0 ? first.boost().movePointRight(2).longValueExact() : null,
                promo.view(),
                CartRepeats.view(visits, mode, ask.start(), ask.repeat(), zone),
                preferredView(ask.preferredMaidId(), cart, candidates, mode, ask.start(), current));
    }

    private List<CartService.ItemView> itemViews(Cart cart) {
        int totalMinutes = cart.totalMinutes();
        return cart.items().stream().map(p -> {
            boolean canAdd = p.item().longerThan(p.minutes())
                    .map(next -> totalMinutes - p.minutes() + next.minutes() <= limits.maxMinutes())
                    .orElse(false);
            return new CartService.ItemView(p.item().id(), p.item().name(), p.item().image(), p.minutes(),
                    Labels.minutes(p.minutes()), Labels.rupees(p.price()), Labels.rupees(p.mrp()), canAdd, true);
        }).toList();
    }

    private static List<CartService.Line> lines(CartBilling.Bill shown, CartBilling.Bill first,
                                                List<CartBilling.Bill> bills, CartPromos.Promos promo,
                                                boolean repeats, int visits, CartBilling.Bill full,
                                                PricingRules pricing) {
        List<CartService.Line> lines = new ArrayList<>();
        lines.add(new CartService.Line(Words.say("cart.bill.itemTotal"), Labels.rupees(shown.itemTotal()),
                shown.mrpTotal().compareTo(shown.itemTotal()) > 0 ? Labels.rupees(shown.mrpTotal()) : null, null));
        if (!repeats && first.off().signum() > 0) {
            lines.add(new CartService.Line(promo.offers().get(0).label(), "-" + Labels.rupees(first.off()), null,
                    Words.say("cart.bill.discount.info")));
        }
        if (shown.fee().signum() > 0) {
            lines.add(new CartService.Line(Words.say("cart.bill.fee"), Labels.rupees(shown.fee()), null,
                    Words.say("cart.bill.fee.info")));
        }
        shown.surcharge().ifPresent(sc -> lines.add(new CartService.Line(sc.label(), Labels.rupees(sc.amount()), null,
                Words.say("cart.bill.surcharge.info"))));
        lines.add(new CartService.Line(Words.say("cart.bill.gst"), Labels.rupees(shown.gst()), null,
                Words.say("cart.bill.gst.info", "percent", pricing.gstPercent())));
        if (shown.tip().signum() > 0) {
            lines.add(new CartService.Line(Words.say("cart.bill.tip"), Labels.rupees(shown.tip()), null,
                    Words.say("cart.bill.tip.info")));
        }
        if (shown.boost().signum() > 0) {
            lines.add(new CartService.Line(Words.say("cart.bill.boost"), Labels.rupees(shown.boost()), null,
                    Words.say("cart.bill.boost.info")));
        }
        if (repeats) {
            lines.add(new CartService.Line(Words.say("cart.bill.weekly", "visits", visits),
                    Words.say("cart.bill.weekly.value", "visits", visits, "amount", Labels.rupees(full.total())), null,
                    Words.say("cart.bill.weekly.info")));
            for (Discount.Kind kind : Discount.Kind.values()) {
                List<CartBilling.Bill> with = bills.stream()
                        .filter(b -> b.offer() != null && b.offer().kind() == kind).toList();
                if (!with.isEmpty()) {
                    BigDecimal off = with.stream().map(CartBilling.Bill::discount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    String label = kind == Discount.Kind.PASS
                            ? Words.say("cart.bill.pass.weekly", "visits", Labels.plural(with.size(), "visit", "visits"))
                            : Words.say("cart.bill.coupon.weekly", "coupon", with.get(0).offer().label());
                    lines.add(new CartService.Line(label, "-" + Labels.rupees(off), null,
                            Words.say("cart.bill.weekly.discount.info")));
                }
            }
        }
        return lines;
    }

    private static CartService.Tips tips(PricingRules pricing, boolean repeats) {
        List<Integer> amounts = pricing.tipOptions();
        List<CartService.TipOption> options = new ArrayList<>();
        for (int i = 0; i < amounts.size(); i++) {
            boolean popular = amounts.size() > 1 && i == amounts.size() / 2;
            options.add(new CartService.TipOption(amounts.get(i), Labels.rupees(amounts.get(i)),
                    popular ? Words.say("cart.tip.popular") : null));
        }
        return new CartService.Tips(Words.say("cart.tips.title"),
                Words.say(repeats ? "cart.tips.note.weekly" : "cart.tips.note"), options);
    }

    private static CartService.About about(Cart cart) {
        long included = cart.items().stream().flatMap(p -> p.item().included().stream()).distinct().count();
        long excluded = cart.items().stream().flatMap(p -> p.item().excluded().stream()).distinct().count();
        return new CartService.About(Words.say("cart.about.title"), Words.say("cart.about.counts",
                "inclusions", Labels.plural(included, "inclusion", "inclusions"),
                "exclusions", Labels.plural(excluded, "exclusion", "exclusions")));
    }

    /** Whether the professional the customer asked for can take this visit; null when they asked for nobody. */
    private CartService.PreferredView preferredView(String maidId, Cart cart, List<Maid> candidates,
                                                    CartService.Mode mode, Instant start, RuleSet current) {
        if (maidId == null || maidId.isBlank()) {
            return null;
        }
        Maid maid = maids.findById(maidId).orElse(null);
        if (maid == null) {
            return null;
        }
        String first = maid.name().split(" ")[0];
        if (candidates.stream().noneMatch(m -> m.id().equals(maidId))) {
            return new CartService.PreferredView(maidId, maid.name(), false,
                    Words.say("cart.preferred.cant", "name", first));
        }
        if (mode == CartService.Mode.SCHEDULED && start == null) {
            return new CartService.PreferredView(maidId, maid.name(), null,
                    Words.say("cart.preferred.pickTime", "name", first));
        }
        return times.quotedReach(cart, List.of(maid), mode, start, current) == CartTimes.Reach.FREE
                ? new CartService.PreferredView(maidId, maid.name(), true, Words.say("cart.preferred.free", "name", first))
                : new CartService.PreferredView(maidId, maid.name(), false, Words.say("cart.preferred.busy", "name", first));
    }
}
