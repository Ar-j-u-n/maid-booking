package com.example.maidbooking.infrastructure.payment;

import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stand-in for a real provider. Approves everything except instruments containing "decline"
 * (e.g. card token tok_decline, UPI id decline@okbank). Like real gateways it dedupes by idempotency key.
 */
public final class MockPaymentGateway implements PaymentGateway {

    private final Map<String, Response> charges = new ConcurrentHashMap<>();
    private final Map<String, Response> refunds = new ConcurrentHashMap<>();
    private final AtomicInteger chargesExecuted = new AtomicInteger();
    private final AtomicInteger refundsExecuted = new AtomicInteger();

    @Override
    public Response charge(ChargeRequest request) {
        return charges.computeIfAbsent(request.idempotencyKey().value(), key -> {
            chargesExecuted.incrementAndGet();
            if (request.instrument().toLowerCase().contains("decline")) {
                return Response.declined("Declined by issuer (mock)");
            }
            return Response.approved("mock_ch_" + UUID.randomUUID());
        });
    }

    @Override
    public Response refund(String chargeReference, BigDecimal amount, IdempotencyKey key) {
        return refunds.computeIfAbsent(key.value(), k -> {
            refundsExecuted.incrementAndGet();
            return Response.approved("mock_rf_" + UUID.randomUUID());
        });
    }

    /** Charges actually executed (dedupe hits excluded). */
    public int chargesExecuted() {
        return chargesExecuted.get();
    }

    public int refundsExecuted() {
        return refundsExecuted.get();
    }
}
