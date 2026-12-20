package com.example.maidbooking.domain.payment;

import java.math.BigDecimal;

/**
 * What is sent to the payment gateway. {@code instrument} is a token or handle (card token, VPA,
 * wallet id), never raw card data. The idempotency key goes along so the gateway can dedupe too.
 */
public record ChargeRequest(IdempotencyKey idempotencyKey, PaymentMethod method, BigDecimal amount, String instrument) {
}
