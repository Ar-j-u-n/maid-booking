package com.example.maidbooking.application;

import com.example.maidbooking.domain.maid.Maid;
import java.math.BigDecimal;

/** A search hit with the price of the requested window. */
public record MaidMatch(Maid maid, BigDecimal quotedPrice) {
}
