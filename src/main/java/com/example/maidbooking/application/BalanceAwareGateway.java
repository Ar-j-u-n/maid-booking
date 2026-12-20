package com.example.maidbooking.application;

import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import java.math.BigDecimal;

/**
 * The gateway the payment and refund paths use. Payments from the customer's balance are settled in the
 * ledger; everything else goes to the external (simulated) provider. Callers can't tell the difference, so
 * holds, idempotency and refunds work the same for every method.
 *
 * <p>A balance payment's reference is {@code balance:<accountId>:<paymentKey>}, which is how a refund finds its
 * way back to the same balance.
 */
public final class BalanceAwareGateway implements PaymentGateway {

    private static final String PREFIX = "balance:";

    private final PaymentGateway external;
    private final WalletLedger ledger;

    public BalanceAwareGateway(PaymentGateway external, WalletLedger ledger) {
        this.external = external;
        this.ledger = ledger;
    }

    @Override
    public Response charge(ChargeRequest request) {
        if (request.method() != PaymentMethod.BALANCE) {
            return external.charge(request);
        }
        String accountId = request.instrument().substring(PREFIX.length());
        String key = request.idempotencyKey().value();
        WalletLedger.Debit debit = ledger.pay(accountId, request.amount(), key);
        return debit.approved() ? Response.approved(PREFIX + accountId + ":" + key) : Response.declined(debit.declineReason());
    }

    @Override
    public Response refund(String chargeReference, BigDecimal amount, IdempotencyKey key) {
        if (chargeReference == null || !chargeReference.startsWith(PREFIX)) {
            return external.refund(chargeReference, amount, key);
        }
        String rest = chargeReference.substring(PREFIX.length());
        int split = rest.indexOf(':');
        ledger.refundPayment(rest.substring(0, split), amount, rest.substring(split + 1), key.value());
        return Response.approved("balance-refund:" + key.value());
    }
}
