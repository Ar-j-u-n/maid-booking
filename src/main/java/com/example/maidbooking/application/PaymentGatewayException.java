package com.example.maidbooking.application;

/** The payment provider refused or failed an operation we can't complete without it (e.g. a refund). */
public class PaymentGatewayException extends RuntimeException {

    public PaymentGatewayException(String message) {
        super(message);
    }
}
