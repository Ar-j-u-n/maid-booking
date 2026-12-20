package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.DaySlotService.DaySlots;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A maid's open visits on one date, with the price of one visit for the service (busy-time surcharges are on
 * the slots) and the rule version the prices come from.
 */
public record DaySlotsResponse(MaidResponse maid, Skill service, LocalDate date, BigDecimal price, List<SlotDto> slots,
                               int ruleVersion) {

    public static DaySlotsResponse from(DaySlots day) {
        return new DaySlotsResponse(MaidResponse.from(day.maid()), day.service(), day.date(), day.price(),
                day.slots().stream().map(slot -> SlotDto.from(slot, day.surcharge(slot).orElse(null))).toList(),
                day.rules().version());
    }
}
