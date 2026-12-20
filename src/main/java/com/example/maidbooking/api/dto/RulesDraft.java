package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.domain.rules.CancellationRules;
import com.example.maidbooking.domain.rules.PartnerRules;
import com.example.maidbooking.domain.rules.PassRules;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.SlotRules;
import com.example.maidbooking.domain.rules.WalletRules;
import java.time.Instant;

/**
 * A new rule version to publish: every part, as {@code GET /api/v1/rules/current} returns them.
 * {@code baseVersion} is the newest version the admin started from: if another has been published since, the
 * draft is refused (409 RULES_CHANGED). {@code effectiveFrom} defaults to now and can't be in the past;
 * {@code wallet} and {@code pass} left out keep the current ones.
 */
public record RulesDraft(Integer baseVersion, Instant effectiveFrom, String note, PricingRules pricing, SlotRules slots,
                         CancellationRules cancellation, PartnerRules partner, WalletRules wallet,
                         PassRules pass) {

    public RuleBook.Draft toDraft() {
        return new RuleBook.Draft(baseVersion, effectiveFrom, note, pricing, slots, cancellation, partner, wallet,
                pass);
    }
}
