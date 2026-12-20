package com.example.maidbooking.api.dto;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.Surcharge;
import java.math.BigDecimal;
import java.time.Instant;

/** An open visit. {@code surcharge} is the extra for a busy time (0 if none), with its {@code surchargeLabel}. */
public record SlotDto(Instant start, Instant end, BigDecimal surcharge, String surchargeLabel) {

    public static SlotDto from(TimeSlot slot) {
        return new SlotDto(slot.start(), slot.end(), BigDecimal.ZERO.setScale(2), null);
    }

    public static SlotDto from(TimeSlot slot, Surcharge surcharge) {
        return surcharge == null ? from(slot)
                : new SlotDto(slot.start(), slot.end(), surcharge.amount(), surcharge.label());
    }
}
