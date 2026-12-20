package com.example.maidbooking.application;

import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;

/**
 * Visit photos, set in {@code visit-photos.*} (see the server README, Visit photos).
 *
 * @param maxBytes    the largest upload accepted
 * @param maxPerKind  the most before photos, and the most after photos, one visit keeps
 * @param minBefore   before photos needed to start a visit with the code (0: none)
 * @param minAfter    after photos needed to finish a visit (0: none)
 * @param keepDays    photos are deleted this many days after they were taken
 * @param linkMinutes how long a link to a photo works: between this and twice this (see {@link PhotoLinks})
 * @param maxSide     a picture longer than this on its longest side is shrunk to it before it is kept
 */
public record VisitPhotoRules(int maxBytes, int maxPerKind, int minBefore, int minAfter, int keepDays,
                              int linkMinutes, int maxSide) {

    public VisitPhotoRules {
        if (maxBytes < 10_000 || maxPerKind < 1 || minBefore < 0 || minAfter < 0 || minBefore > maxPerKind
                || minAfter > maxPerKind || keepDays < 1 || linkMinutes < 1 || maxSide < 320) {
            throw new ValidationException("Visit photo rules are out of range");
        }
    }

    public static VisitPhotoRules standard() {
        return new VisitPhotoRules(2 * 1024 * 1024, 4, 1, 1, 90, 10, 2560);
    }

    /** Photos of {@code kind} a visit needs before it can move on. */
    public int minimum(PhotoKind kind) {
        return kind == PhotoKind.BEFORE ? minBefore : minAfter;
    }

    public Duration keep() {
        return Duration.ofDays(keepDays);
    }

    public Duration linkLifetime() {
        return Duration.ofMinutes(linkMinutes);
    }

    /** "2 MB", for the refusal of a bigger upload. */
    public String maxSizeLabel() {
        return maxBytes % (1024 * 1024) == 0 ? (maxBytes / (1024 * 1024)) + " MB" : (maxBytes / 1024) + " KB";
    }
}
