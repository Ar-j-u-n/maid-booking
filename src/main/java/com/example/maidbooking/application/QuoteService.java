package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.PriceBreakdown;
import com.example.maidbooking.domain.rules.RefundStep;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * What a visit will cost, and what cancelling it would refund, under the rules in force: the app shows this
 * at checkout instead of working prices out itself. Booking the same visit charges the same total, unless a
 * new rule version takes effect in between (the quote names its version).
 */
public final class QuoteService {

    private final MaidRepository maids;
    private final RuleBook rules;
    private final Clock clock;

    public QuoteService(MaidRepository maids, RuleBook rules, Clock clock) {
        this.maids = maids;
        this.rules = rules;
        this.clock = clock;
    }

    /** @param durationMinutes null for the shortest length that is an hour or more (60 by default) */
    public Quote quote(String maidId, Skill service, Instant start, Integer durationMinutes, BigDecimal tip) {
        if (maidId == null || maidId.isBlank()) {
            throw new ValidationException("maidId is required");
        }
        if (service == null) {
            throw new ValidationException("service is required");
        }
        if (start == null) {
            throw new ValidationException("start is required");
        }
        if (!start.isAfter(clock.instant())) {
            throw new ValidationException("start must be in the future");
        }
        Maid maid = maids.findById(maidId).filter(Maid::isListed).orElseThrow(() -> new NotFoundException("Maid", maidId));
        if (!maid.offers(service)) {
            throw new ValidationException(Words.say("booking.doesNotOffer", "name", maid.name(), "service", service));
        }
        RuleSet current = rules.current();
        Duration length = Duration.ofMinutes(durationMinutes == null ? defaultMinutes(current) : durationMinutes);
        current.pricing().checkDuration(length);
        BigDecimal checkedTip = current.pricing().checkTip(tip);
        TimeSlot slot = TimeSlot.starting(start, length);
        PriceBreakdown price = current.pricing().price(maid.pricing(), service, slot, maid.zone(), checkedTip);
        return new Quote(current.version(), maid, service, slot, price,
                start.plus(current.slots().arrivalWindow()),
                current.cancellation().schedule(start, price.total(), price.tip()),
                current.cancellation().summary(), current.pricing().tipOptions(), current.pricing().durationsMinutes());
    }

    private static int defaultMinutes(RuleSet rules) {
        return rules.pricing().durationsMinutes().stream().filter(m -> m >= 60).findFirst()
                .orElse(rules.pricing().durationsMinutes().get(0));
    }

    /**
     * @param arriveBy the professional arrives between the start and this time
     * @param refunds  cancel before each step's time to get its refund; after the last, nothing
     * @param tipOptions and {@code durations}: what checkout can offer under the same rules
     */
    public record Quote(int ruleVersion, Maid maid, Skill service, TimeSlot slot, PriceBreakdown price,
                        Instant arriveBy, List<RefundStep> refunds, String cancellationPolicy,
                        List<Integer> tipOptions, List<Integer> durationsMinutes) {
    }
}
