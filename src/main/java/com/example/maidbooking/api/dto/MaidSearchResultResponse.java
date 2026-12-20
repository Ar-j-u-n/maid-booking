package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.MaidMatch;
import java.math.BigDecimal;

public record MaidSearchResultResponse(MaidResponse maid, BigDecimal quotedPrice) {

    public static MaidSearchResultResponse from(MaidMatch match) {
        return new MaidSearchResultResponse(MaidResponse.from(match.maid()), match.quotedPrice());
    }
}
