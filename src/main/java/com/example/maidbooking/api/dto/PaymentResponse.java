package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record PaymentResponse(
        String id,
        String bookingId,
        String occurrenceId,
        PaymentMethod method,
        BigDecimal amount,
        PaymentStatus status,
        String gatewayReference,
        String failureReason,
        BigDecimal refundedAmount,
        Instant createdAt,
        Instant refundedAt,
        RefundDestination refundedTo) {

    public static PaymentResponse from(PaymentRecord payment) {
        return new PaymentResponse(payment.id(), payment.bookingId(), payment.occurrenceId(), payment.method(),
                payment.amount(), payment.status(), payment.gatewayReference(), payment.failureReason(),
                payment.refundedAmount(), payment.createdAt(), payment.refundedAt(), payment.refundedTo());
    }
}
