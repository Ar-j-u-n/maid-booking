package com.example.maidbooking.domain.relationship;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A gift card a customer bought (simulated UPI or card) to give someone. Whoever has the {@code code} can add
 * {@code amount} to their Money as cash, once, before {@code expiresAt}. The code is a bearer secret: only the buyer
 * is shown it, and it is looked up by {@code codeHash}.
 *
 * @param redeemedBy the account that added it to their Money; null while unused
 */
public record GiftCard(String id, String code, String codeHash, String buyerId, BigDecimal amount,
                       Instant purchasedAt, Instant expiresAt, String method, String paymentReference,
                       String redeemedBy, Instant redeemedAt) {

    public enum State { UNUSED, USED, EXPIRED }

    public GiftCard {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(codeHash, "codeHash");
        Objects.requireNonNull(buyerId, "buyerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(purchasedAt, "purchasedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public State stateAt(Instant now) {
        if (redeemedBy != null) {
            return State.USED;
        }
        return now.isBefore(expiresAt) ? State.UNUSED : State.EXPIRED;
    }

    public GiftCard redeemed(String accountId, Instant at) {
        return new GiftCard(id, code, codeHash, buyerId, amount, purchasedAt, expiresAt, method, paymentReference,
                accountId, at);
    }

    /** The last four characters, for admins and receipts; never the whole code. */
    public String lastFour() {
        return code.substring(code.length() - 4);
    }
}
