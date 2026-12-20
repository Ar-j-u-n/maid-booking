package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.cancellation.RefundResult;
import java.math.BigDecimal;
import java.util.List;

public record CancellationResult(Booking booking, List<RefundResult> refunds) {

    public BigDecimal totalRefunded() {
        return refunds.stream().map(RefundResult::refundAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
