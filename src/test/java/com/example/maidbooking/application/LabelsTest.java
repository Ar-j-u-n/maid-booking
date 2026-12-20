package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class LabelsTest {

    @Test
    void moneyIsWrittenTheIndianWay() {
        assertThat(Labels.rupees(new BigDecimal("47.00"))).isEqualTo("₹47");
        assertThat(Labels.rupees(new BigDecimal("54.6"))).isEqualTo("₹54.60");
        assertThat(Labels.rupees(new BigDecimal("190.05"))).isEqualTo("₹190.05");
        assertThat(Labels.rupees(new BigDecimal("1250"))).isEqualTo("₹1,250");
        assertThat(Labels.rupees(new BigDecimal("125000.5"))).isEqualTo("₹1,25,000.50");
        assertThat(Labels.rupees(new BigDecimal("12345678"))).isEqualTo("₹1,23,45,678");
    }

    @Test
    void ratingsTimesAndDays() {
        assertThat(Labels.rating(4.85, 74_400)).isEqualTo("4.9 (74.4k)");
        assertThat(Labels.rating(4.8, 2_000)).isEqualTo("4.8 (2k)");
        assertThat(Labels.rating(4.0, 950)).isEqualTo("4.0 (950)");
        assertThat(Labels.count(1_250_000)).isEqualTo("1.3M");
        assertThat(Labels.time(LocalTime.of(9, 30))).isEqualTo("9:30 am");
        assertThat(Labels.time(LocalTime.of(12, 0))).isEqualTo("12:00 pm");
        assertThat(Labels.time(LocalTime.of(0, 5))).isEqualTo("12:05 am");
        assertThat(Labels.hour(LocalTime.of(21, 0))).isEqualTo("9 pm");
        assertThat(Labels.minutes(90)).isEqualTo("90 mins");
        LocalDate today = LocalDate.of(2027, 1, 4);
        assertThat(Labels.day(today, today)).isEqualTo("Today");
        assertThat(Labels.day(today.plusDays(1), today)).isEqualTo("Tomorrow");
        assertThat(Labels.day(today.plusDays(2), today)).isEqualTo("Wed, 6 Jan");
    }

    @Test
    void aBookingIsReferredToByAShortCodeNotItsId() {
        assertThat(Labels.reference("c2c8593b-f47f-457e-b873-3bade1bda350")).isEqualTo("#C2C8593B");
        assertThat(Labels.reference("BK-1")).isEqualTo("#BK1");
    }
}
