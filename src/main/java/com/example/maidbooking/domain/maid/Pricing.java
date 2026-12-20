package com.example.maidbooking.domain.maid;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Hourly pricing: one base rate, optionally overridden per service (a cook may charge more for cooking
 * than for dishes). Slots are charged pro rata to the second and rounded to 2 decimals.
 */
public record Pricing(BigDecimal hourlyRate, Map<Skill, BigDecimal> serviceRates) {

    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

    public Pricing {
        hourlyRate = positive(hourlyRate, "Hourly rate");
        Map<Skill, BigDecimal> rates = new EnumMap<>(Skill.class);
        if (serviceRates != null) {
            serviceRates.forEach((skill, rate) -> {
                if (skill == null) {
                    throw new ValidationException("Service rates need a service");
                }
                rates.put(skill, positive(rate, "Rate for " + skill));
            });
        }
        serviceRates = Collections.unmodifiableMap(rates);
    }

    public Pricing(BigDecimal hourlyRate) {
        this(hourlyRate, Map.of());
    }

    public static Pricing perHour(String rate) {
        return new Pricing(new BigDecimal(rate));
    }

    public Pricing withServiceRate(Skill service, String rate) {
        Map<Skill, BigDecimal> rates = new EnumMap<>(Skill.class);
        rates.putAll(serviceRates);
        rates.put(service, new BigDecimal(rate));
        return new Pricing(hourlyRate, rates);
    }

    /** The hourly rate for this service: its own rate if set, else the base rate. */
    public BigDecimal rateFor(Skill service) {
        return service == null ? hourlyRate : serviceRates.getOrDefault(service, hourlyRate);
    }

    /** Price of the slot at the base rate. */
    public BigDecimal priceFor(TimeSlot slot) {
        return priceFor(null, slot);
    }

    public BigDecimal priceFor(Skill service, TimeSlot slot) {
        BigDecimal seconds = BigDecimal.valueOf(slot.duration().toSeconds());
        return rateFor(service).multiply(seconds).divide(SECONDS_PER_HOUR, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal positive(BigDecimal rate, String what) {
        if (rate == null || rate.signum() <= 0) {
            throw new ValidationException(what + " must be positive");
        }
        return rate.setScale(2, RoundingMode.HALF_UP);
    }
}
