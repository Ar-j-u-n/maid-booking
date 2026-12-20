package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.Job;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * One visit in the partner app's jobs list. {@code payout} is what the professional gets for it after
 * commission, at what the customer has paid less refunds (0 for a visit refunded in full). {@code tasks} is what the
 * visit is for: a cart's tasks, or one task from {@code service}. {@code boost} is the customer's boost, already in
 * {@code payout} and all of it the professional's: they were asked outside their usual hours (0 if none).
 * {@code photos} are the professional's own before and after photos of the visit, with how many each step needs.
 */
public record JobResponse(
        String bookingId,
        String occurrenceId,
        Skill service,
        Instant start,
        Instant end,
        BigDecimal price,
        BigDecimal payout,
        BookingStatus bookingStatus,
        OccurrenceStatus occurrenceStatus,
        PartnerDecision partnerDecision,
        VisitStatus visitStatus,
        Instant startedAt,
        Instant completedAt,
        CustomerDto customer,
        Instant createdAt,
        List<TaskResponse> tasks,
        BigDecimal boost,
        VisitPhotoService.PhotosView photos) {

    /**
     * @param tasks  what the visit is for
     * @param photos the professional's photos of the visit
     */
    public static JobResponse from(Job job, List<TaskResponse> tasks, VisitPhotoService.PhotosView photos) {
        var booking = job.booking();
        var occurrence = job.occurrence();
        return new JobResponse(booking.id(), occurrence.id(), booking.service(), occurrence.slot().start(),
                occurrence.slot().end(), occurrence.price(), job.payout(), booking.status(), occurrence.status(),
                booking.partnerDecision(), occurrence.visitStatus(), occurrence.startedAt(),
                occurrence.completedAt(), CustomerDto.from(booking.customer()), booking.createdAt(), tasks,
                occurrence.boost(), photos);
    }
}
