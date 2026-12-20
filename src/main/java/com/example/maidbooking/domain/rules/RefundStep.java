package com.example.maidbooking.domain.rules;

import java.math.BigDecimal;
import java.time.Instant;

/** "Cancel before {@code until}: {@code refund} back ({@code percent}% of the visit, plus any tip)." */
public record RefundStep(Instant until, int percent, BigDecimal refund) {
}
