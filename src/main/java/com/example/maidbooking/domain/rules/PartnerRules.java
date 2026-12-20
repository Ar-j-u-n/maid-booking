package com.example.maidbooking.domain.rules;

import com.example.maidbooking.domain.partner.Commission;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;

/**
 * The professional's side of the rules.
 *
 * @param commissionPercent   the platform's share of each visit; tips and boosts are never commissioned
 * @param acceptWithinMinutes how long a professional has to accept a paid booking before it is offered to someone
 *                            else; 0 (a rule set saved before this existed) means {@link #DEFAULT_ACCEPT_WITHIN}
 */
public record PartnerRules(int commissionPercent, int acceptWithinMinutes) {

    public static final int DEFAULT_ACCEPT_WITHIN = 15;

    public PartnerRules {
        if (commissionPercent < 0 || commissionPercent > 50) {
            throw new ValidationException("Commission must be 0 to 50%");
        }
        acceptWithinMinutes = acceptWithinMinutes == 0 ? DEFAULT_ACCEPT_WITHIN : acceptWithinMinutes;
        if (acceptWithinMinutes < 2 || acceptWithinMinutes > 240) {
            throw new ValidationException("Time to accept must be 2 to 240 minutes");
        }
    }

    public PartnerRules(int commissionPercent) {
        this(commissionPercent, DEFAULT_ACCEPT_WITHIN);
    }

    public Commission commission() {
        return new Commission(commissionPercent);
    }

    public Duration acceptWithin() {
        return Duration.ofMinutes(acceptWithinMinutes);
    }
}
