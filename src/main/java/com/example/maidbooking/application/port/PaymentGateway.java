package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.math.BigDecimal;

/** The external payment provider. */
public interface PaymentGateway {

    Response charge(ChargeRequest request);

    Response refund(String chargeReference, BigDecimal amount, IdempotencyKey key);

    record Response(boolean approved, String reference, String declineReason) {

        public static Response approved(String reference) {
            return new Response(true, reference, null);
        }

        public static Response declined(String reason) {
            return new Response(false, null, reason);
        }
    }
}
