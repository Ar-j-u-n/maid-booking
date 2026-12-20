package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.cancellation.RefundResult;
import java.math.BigDecimal;
import java.util.List;

public record CancellationResponse(BookingResponse booking, List<RefundResult> refunds, BigDecimal totalRefunded) {
}
