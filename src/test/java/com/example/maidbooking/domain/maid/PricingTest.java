package com.example.maidbooking.domain.maid;

import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PricingTest {

    private final Pricing pricing = Pricing.perHour("300").withServiceRate(Skill.COOKING, "549");

    @Test
    void aServiceRateOverridesTheBaseRate() {
        assertThat(pricing.rateFor(Skill.COOKING)).isEqualByComparingTo("549");
        assertThat(pricing.rateFor(Skill.CLEANING)).isEqualByComparingTo("300");
        assertThat(pricing.priceFor(Skill.COOKING, slot("2027-01-05T10:00", "2027-01-05T10:30")))
                .isEqualByComparingTo("274.50");
        assertThat(pricing.priceFor(slot("2027-01-05T10:00", "2027-01-05T11:00"))).isEqualByComparingTo("300");
    }

    @Test
    void serviceRatesMustBePositive() {
        assertThatThrownBy(() -> new Pricing(BigDecimal.TEN, Map.of(Skill.COOKING, BigDecimal.ZERO)))
                .isInstanceOf(ValidationException.class).hasMessageContaining("COOKING");
    }
}
