package com.example.maidbooking.domain.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The per-action settings: off unless named, and a typo is an error rather than a check quietly left off. */
class IntegrityPolicyTest {

    @Test
    void everyActionIsOffUnlessNamed() {
        IntegrityPolicy policy = IntegrityPolicy.parse(Map.of("partner-arrived", "record", "wallet-top-up", "BLOCK"));

        assertThat(policy.modeFor(IntegrityAction.PARTNER_ARRIVED)).isEqualTo(IntegrityMode.RECORD);
        assertThat(policy.modeFor(IntegrityAction.WALLET_TOP_UP)).isEqualTo(IntegrityMode.BLOCK);
        assertThat(policy.modeFor(IntegrityAction.REFERRAL)).isEqualTo(IntegrityMode.OFF);
        assertThat(policy.blocksAnything()).isTrue();
        assertThat(IntegrityPolicy.parse(null).blocksAnything()).isFalse();
        assertThat(IntegrityPolicy.parse(Map.of())).hasToString("all off");
    }

    @Test
    void unknownActionsAndModesStopTheStart() {
        assertThatThrownBy(() -> IntegrityPolicy.parse(Map.of("partner-arived", "record")))
                .hasMessageContaining("partner-arived");
        // What YAML makes of a bare off.
        assertThatThrownBy(() -> IntegrityPolicy.parse(Map.of("referral", "false")))
                .hasMessageContaining("in quotes");
    }

    @Test
    void theAppsAndTheSettingsUseTheSameNames() {
        assertThat(IntegrityAction.values()).extracting(IntegrityAction::key).containsExactly("partner-sign-in",
                "partner-arrived", "partner-start", "wallet-top-up", "gift-card-buy", "referral");
        assertThat(IntegrityAction.byKey("gift-card-buy")).contains(IntegrityAction.GIFT_CARD_BUY);
    }
}
