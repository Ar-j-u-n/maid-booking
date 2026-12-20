package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class WalletPaymentStrategy implements PaymentMethodStrategy {

    private static final Pattern WALLET_ID = Pattern.compile("[A-Za-z0-9_-]{3,64}");

    @Override
    public PaymentMethod method() {
        return PaymentMethod.WALLET;
    }

    @Override
    public ChargeRequest prepareCharge(PaymentDetails details, BigDecimal amount, IdempotencyKey key) {
        String walletId = details.require("walletId");
        if (!WALLET_ID.matcher(walletId).matches()) {
            throw new ValidationException("details.walletId must be 3-64 letters, digits, '-' or '_'");
        }
        return new ChargeRequest(key, PaymentMethod.WALLET, amount, "wallet:" + walletId);
    }
}
