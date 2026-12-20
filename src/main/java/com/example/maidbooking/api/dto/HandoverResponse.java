package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.cancellation.RefundResult;
import java.math.BigDecimal;
import java.util.List;

/**
 * What became of a job a professional declined or gave up. {@code outcome}: HANDED_ON (another professional has
 * been asked; {@code booking} is null, since it is no longer theirs), WITHDRAWN (nobody else could take it: the
 * customer chooses a new time, a refund or Money, and {@code refunds} lists any refund made at once) or UNCHANGED
 * (nothing to do). {@code booking} never carries the
 * start code.
 */
public record HandoverResponse(String outcome, BookingResponse booking, List<RefundResult> refunds,
                               BigDecimal totalRefunded) {
}
