package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Cards are accepted only as gateway tokens, so the service never handles card numbers. */
public final class CardPaymentStrategy implements PaymentMethodStrategy {

    private static final Pattern TOKEN = Pattern.compile("tok_[A-Za-z0-9_]{4,64}");

    @Override
    public PaymentMethod method() {
        return PaymentMethod.CARD;
    }

    @Override
    public ChargeRequest prepareCharge(PaymentDetails details, BigDecimal amount, IdempotencyKey key) {
        if (details.has("cardNumber")) {
            throw new ValidationException("Raw card numbers are not accepted: send details.cardToken (e.g. tok_visa_4242)");
        }
        String token = details.require("cardToken");
        if (!TOKEN.matcher(token).matches()) {
            throw new ValidationException("details.cardToken must look like tok_xxxx");
        }
        return new ChargeRequest(key, PaymentMethod.CARD, amount, token);
    }
}
