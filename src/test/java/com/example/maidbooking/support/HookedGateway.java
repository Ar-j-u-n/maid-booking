package com.example.maidbooking.support;

import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.infrastructure.payment.MockPaymentGateway;
import java.math.BigDecimal;

/** The mock gateway plus a hook that runs during a charge, to stage races deterministically. */
public final class HookedGateway implements PaymentGateway {

    private final MockPaymentGateway delegate = new MockPaymentGateway();
    private volatile Runnable duringCharge = () -> { };

    public void duringCharge(Runnable hook) {
        this.duringCharge = hook;
    }

    @Override
    public Response charge(ChargeRequest request) {
        duringCharge.run();
        return delegate.charge(request);
    }

    @Override
    public Response refund(String chargeReference, BigDecimal amount, IdempotencyKey key) {
        return delegate.refund(chargeReference, amount, key);
    }

    public int chargesExecuted() {
        return delegate.chargesExecuted();
    }

    public int refundsExecuted() {
        return delegate.refundsExecuted();
    }
}
