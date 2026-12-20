package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.QuoteService.Quote;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.rules.PriceBreakdown;
import com.example.maidbooking.domain.rules.RefundStep;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The bill for one visit, ready to show: {@code lines} add up to {@code total}. Prices include GST;
 * {@code gstIncluded} is the tax inside them, never added on top. {@code refunds}: cancel before each step's
 * {@code until} to get its {@code refund}; after the last step, nothing (tips are always refunded).
 * {@code tipOptions} and {@code durationsMinutes} are what checkout can offer under the same rules.
 */
public record QuoteResponse(int ruleVersion, String maidId, String maidName, Skill service, Instant start,
                            Instant end, Instant arriveBy, List<Line> lines, BigDecimal total, int gstPercent,
                            BigDecimal gstIncluded, List<RefundStep> refunds, String cancellationPolicy,
                            List<Integer> tipOptions, List<Integer> durationsMinutes) {

    /** {@code kind}: VISIT, SURCHARGE or TIP. */
    public record Line(String kind, String label, BigDecimal amount) {
    }

    public static QuoteResponse from(Quote quote) {
        PriceBreakdown price = quote.price();
        long minutes = quote.slot().duration().toMinutes();
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("VISIT", label(quote.service()) + ", " + minutes + " min", price.visit()));
        if (price.surcharge().signum() > 0) {
            lines.add(new Line("SURCHARGE", price.surchargeLabel(), price.surcharge()));
        }
        if (price.tip().signum() > 0) {
            lines.add(new Line("TIP", "Tip for " + quote.maid().name().split(" ")[0], price.tip()));
        }
        return new QuoteResponse(quote.ruleVersion(), quote.maid().id(), quote.maid().name(), quote.service(),
                quote.slot().start(), quote.slot().end(), quote.arriveBy(), lines, price.total(), price.gstPercent(),
                price.gstIncluded(), quote.refunds(), quote.cancellationPolicy(), quote.tipOptions(),
                quote.durationsMinutes());
    }

    private static String label(Skill service) {
        String name = service.name().toLowerCase().replace('_', ' ');
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
