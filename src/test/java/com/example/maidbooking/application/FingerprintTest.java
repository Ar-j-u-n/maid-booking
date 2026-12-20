package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The same request always has the same fingerprint, however its amounts and maps are written. */
class FingerprintTest {

    private static CartService.BookRequest cart(String tip) {
        return new CartService.BookRequest("addr-1", "bengaluru", List.of(new CartService.Item("sweeping-mopping", 60)),
                CartService.Mode.SCHEDULED, Instant.parse("2026-12-22T04:30:00Z"), new BigDecimal(tip));
    }

    @Test
    void amountsCompareByValueSo546And5460AreTheSameRequest() {
        assertThat(Fingerprint.of("top-up", new BigDecimal("54.6"))).isEqualTo(Fingerprint.of("top-up", new BigDecimal("54.60")));
        assertThat(Fingerprint.of(new BigDecimal("0.00"))).isEqualTo(Fingerprint.of(BigDecimal.ZERO));
        assertThat(Fingerprint.of(new BigDecimal("100"))).isEqualTo(Fingerprint.of(new BigDecimal("1E+2")));
        assertThat(Fingerprint.of(new BigDecimal("54.6"))).isNotEqualTo(Fingerprint.of(new BigDecimal("54.66")));
    }

    @Test
    void recordsAreReadFieldByFieldSoATipOf20And2000IsTheSameCheckout() {
        assertThat(Fingerprint.of("acc-1", cart("20"))).isEqualTo(Fingerprint.of("acc-1", cart("20.00")));
        assertThat(Fingerprint.of("acc-1", cart("20"))).isNotEqualTo(Fingerprint.of("acc-1", cart("30")));
        assertThat(Fingerprint.of("acc-1", cart("20"))).isNotEqualTo(Fingerprint.of("acc-2", cart("20")));
    }

    @Test
    void mapsCompareBySortedKeyAndNullsAreWrittenOut() {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("vpa", "a@okbank");
        one.put("amount", new BigDecimal("5.0"));
        Map<String, Object> two = new LinkedHashMap<>();
        two.put("amount", new BigDecimal("5"));
        two.put("vpa", "a@okbank");
        assertThat(Fingerprint.of(one)).isEqualTo(Fingerprint.of(two));
        assertThat(Fingerprint.of("a", null)).isEqualTo("a|null");
    }
}
