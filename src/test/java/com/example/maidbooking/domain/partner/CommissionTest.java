package com.example.maidbooking.domain.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CommissionTest {

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }

    @Test
    void payoutIsWhatWasKeptLessCommissionToTwoDecimalsHalfUp() {
        Commission twenty = new Commission(20);
        assertThat(twenty.payout(money("449"), BigDecimal.ZERO)).isEqualByComparingTo("359.20");
        assertThat(twenty.payout(money("333.33"), BigDecimal.ZERO)).isEqualByComparingTo("266.66");
        assertThat(twenty.payout(money("600.00"), money("300.00"))).isEqualByComparingTo("240.00");
        assertThat(twenty.payout(money("600.00"), money("600.00"))).isEqualByComparingTo("0.00");
        assertThat(new Commission(25).payout(money("0.06"), BigDecimal.ZERO)).isEqualByComparingTo("0.05");
        assertThat(new Commission(0).payout(money("449"), BigDecimal.ZERO)).isEqualByComparingTo("449.00");
    }

    @Test
    void percentMustBeZeroToHundred() {
        assertThatThrownBy(() -> new Commission(101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Commission(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
