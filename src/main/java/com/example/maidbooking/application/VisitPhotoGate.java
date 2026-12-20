package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.photo.PhotoKind;

/**
 * Starting and finishing a visit wait for its photos: {@link #require} throws (409) while the visit's professional has
 * fewer {@code kind} photos than the rules ask for. {@link VisitPhotoService} is the real one.
 */
@FunctionalInterface
public interface VisitPhotoGate {

    /** Asks for no photos: for tests of other rules. */
    VisitPhotoGate OPEN = (booking, occurrenceId, kind) -> { };

    void require(Booking booking, String occurrenceId, PhotoKind kind);
}
