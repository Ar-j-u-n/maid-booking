package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * {@code status} follows payment and cancellation; {@code visitStatus} follows the professional at the door.
 * {@code price} is what the visit costs in all; {@code surcharge} (busy time), {@code tip} and {@code boost} are
 * parts of it. {@code discount} is what a coupon or Pass already took off {@code price}, and
 * {@code discountLabel} names it ("Coupon WELCOME50", "Pass"); null and null when none. {@code photos} are the
 * visit's before and after photos as the caller may see them (empty lists until there are some).
 */
public record OccurrenceResponse(String id, Instant start, Instant end, BigDecimal price, OccurrenceStatus status,
                                 VisitStatus visitStatus, Instant startedAt, Instant completedAt,
                                 BigDecimal surcharge, BigDecimal tip, BigDecimal boost, BigDecimal discount,
                                 String discountLabel, VisitPhotoService.PhotosView photos) {

    public static OccurrenceResponse from(BookingOccurrence occurrence, VisitPhotoService.PhotosView photos) {
        return new OccurrenceResponse(occurrence.id(), occurrence.slot().start(), occurrence.slot().end(),
                occurrence.price(), occurrence.status(), occurrence.visitStatus(), occurrence.startedAt(),
                occurrence.completedAt(), occurrence.surcharge(), occurrence.tip(), occurrence.boost(),
                occurrence.discount() == null ? null : occurrence.discount().amount(),
                occurrence.discount() == null ? null : occurrence.discount().label(), photos);
    }
}
