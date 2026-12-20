package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import org.junit.jupiter.api.Test;

class TrackingRulesTest {

    private final TrackingRules rules = TrackingRules.standard();

    @Test
    void theWayIsTimedAtCitySpeedInWholeMinutesAndNeverLessThanOne() {
        assertThat(rules.etaMinutes(4.5)).isEqualTo(15);
        assertThat(rules.etaMinutes(4.51)).isEqualTo(16);
        assertThat(rules.etaMinutes(0.05)).isEqualTo(1);
        assertThat(rules.etaMinutes(0)).isEqualTo(1);
        assertThat(new TrackingRules(180, 30, 120, 10).etaMinutes(4.5)).isEqualTo(9);
    }

    @Test
    void rulesOutOfRangeAreABug() {
        assertThatThrownBy(() -> new TrackingRules(5, 18, 120, 10)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new TrackingRules(180, 0, 120, 10)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new TrackingRules(180, 18, 120, 0)).isInstanceOf(ValidationException.class);
    }
}
