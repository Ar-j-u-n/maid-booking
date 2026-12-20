package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.OnboardMaidCommand;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code mobile} is optional: the professional's partner-app login, any common Indian format. */
public record OnboardMaidRequest(
        @NotBlank String name,
        @NotBlank String locality,
        @NotEmpty Set<Skill> skills,
        @NotNull @Positive BigDecimal hourlyRate,
        @NotNull Gender gender,
        @NotNull @DecimalMin("0.0") @DecimalMax("5.0") Double rating,
        @NotEmpty List<@Valid @NotNull AvailabilityWindowDto> availability,
        String timeZone,
        Map<Skill, @Positive BigDecimal> serviceRates,
        String bio,
        List<String> languages,
        @PositiveOrZero Integer experienceYears,
        @PositiveOrZero Integer reviewCount,
        String mobile) {

    private static final String DEFAULT_ZONE = "Asia/Kolkata";

    public OnboardMaidCommand toCommand() {
        MaidProfile profile = new MaidProfile(bio, languages, experienceYears == null ? 0 : experienceYears,
                reviewCount == null ? 0 : reviewCount, mobile);
        return new OnboardMaidCommand(name, locality, skills, new Pricing(hourlyRate, serviceRates), gender, rating,
                AvailabilityWindowDto.toDomain(availability), zone(), profile);
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(timeZone == null || timeZone.isBlank() ? DEFAULT_ZONE : timeZone);
        } catch (DateTimeException e) {
            throw new ValidationException("Unknown timeZone '" + timeZone + "'");
        }
    }
}
