package com.example.maidbooking.domain.integrity;

import java.util.Arrays;
import java.util.Optional;

/**
 * A request worth knowing that a real, unmodified copy of our app on a real phone made it: the actions
 * {@link IntegrityPolicy} can be set for. The apps name the same actions ({@code SensitiveAction} in the app's core),
 * so each can ask the phone for a fresh attestation token before sending the request.
 */
public enum IntegrityAction {
    /** A professional signing in ({@code POST /auth/verify} with a partner code). */
    PARTNER_SIGN_IN("partner-sign-in"),
    /** A professional saying "I've arrived". */
    PARTNER_ARRIVED("partner-arrived"),
    /** A professional starting a visit with the customer's code. */
    PARTNER_START("partner-start"),
    /** Adding Money to the balance. */
    WALLET_TOP_UP("wallet-top-up"),
    /** Buying a gift card. */
    GIFT_CARD_BUY("gift-card-buy"),
    /** Using a friend's referral code. */
    REFERRAL("referral");

    private final String key;

    IntegrityAction(String key) {
        this.key = key;
    }

    /** The name in {@code integrity.actions} and in the apps. */
    public String key() {
        return key;
    }

    public static Optional<IntegrityAction> byKey(String key) {
        return Arrays.stream(values()).filter(action -> action.key.equals(key)).findFirst();
    }
}
