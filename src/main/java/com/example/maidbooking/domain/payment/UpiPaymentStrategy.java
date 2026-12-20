package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class UpiPaymentStrategy implements PaymentMethodStrategy {

    private static final Pattern VPA = Pattern.compile("[A-Za-z0-9._-]{2,256}@[A-Za-z]{2,64}");

    @Override
    public PaymentMethod method() {
        return PaymentMethod.UPI;
    }

    @Override
    public ChargeRequest prepareCharge(PaymentDetails details, BigDecimal amount, IdempotencyKey key) {
        String vpa = details.require("vpa");
        if (!VPA.matcher(vpa).matches()) {
            throw new ValidationException("details.vpa must be a UPI id such as name@okbank");
        }
        return new ChargeRequest(key, PaymentMethod.UPI, amount, vpa.toLowerCase());
    }
}
