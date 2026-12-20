package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.VisitPhotoRules;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** {@code visit-photos.*}: see {@link VisitPhotoRules}. Anything not set takes the standard value. */
@ConfigurationProperties(prefix = "visit-photos")
public record VisitPhotosProperties(DataSize maxSize, Integer maxPerKind, Integer minBefore, Integer minAfter,
                                    Integer keepDays, Integer linkMinutes, Integer maxSide, Long sweepMinutes) {

    public VisitPhotoRules rules() {
        VisitPhotoRules standard = VisitPhotoRules.standard();
        return new VisitPhotoRules(
                maxSize == null ? standard.maxBytes() : Math.toIntExact(maxSize.toBytes()),
                maxPerKind == null ? standard.maxPerKind() : maxPerKind,
                minBefore == null ? standard.minBefore() : minBefore,
                minAfter == null ? standard.minAfter() : minAfter,
                keepDays == null ? standard.keepDays() : keepDays,
                linkMinutes == null ? standard.linkMinutes() : linkMinutes,
                maxSide == null ? standard.maxSide() : maxSide);
    }

    /** How often old photos are deleted; 0 turns it off. */
    public long sweepEveryMinutes() {
        return sweepMinutes == null ? 60 : sweepMinutes;
    }
}
