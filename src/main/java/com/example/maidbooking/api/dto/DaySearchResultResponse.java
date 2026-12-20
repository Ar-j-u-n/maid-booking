package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.DaySlotService.DayMatch;
import java.math.BigDecimal;

/** A maid who can come on the searched date: her first open visit and how many open visits match. */
public record DaySearchResultResponse(MaidResponse maid, BigDecimal price, SlotDto earliestSlot, int matchingSlots) {

    public static DaySearchResultResponse from(DayMatch match) {
        return new DaySearchResultResponse(MaidResponse.from(match.maid()), match.price(),
                SlotDto.from(match.earliestSlot()), match.matchingSlots());
    }
}
