package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.PaymentRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A booking as it stands now. {@code holdExpiresAt} is when an unpaid one-off booking lets go of its slot
 * (null for recurring series). {@code latestPayment} is the most recent attempt, declined ones included;
 * {@code totalRefunded} adds up every refund on the booking. {@code partnerDecision} is the professional's
 * answer; {@code startCode} is the 4-digit code the customer reads out so the professional can start a visit.
 * {@code ruleVersion} is the rule set the booking was priced under; its refunds and payout follow it.
 * {@code tasks} is what the visit is for (one task from {@code service} for a booking made before the cart);
 * {@code display} is the booking written up for a list; {@code cancel} says whether it can be cancelled now.
 */
public record BookingResponse(
        String id,
        String maidId,
        String maidName,
        String locality,
        String customerId,
        BookingType type,
        Skill service,
        BookingStatus status,
        BigDecimal activeTotal,
        Instant createdAt,
        Instant holdExpiresAt,
        CustomerDto customer,
        List<OccurrenceResponse> occurrences,
        PaymentResponse latestPayment,
        BigDecimal totalRefunded,
        PartnerDecision partnerDecision,
        String startCode,
        int ruleVersion,
        List<TaskResponse> tasks,
        BookingDisplay display,
        CancelState cancel) {

    /**
     * @param maid     the booked maid, or null if unknown
     * @param payments every payment attempt on the booking
     * @param photos   each visit's photos, as the caller may see them
     */
    public static BookingResponse from(Booking booking, Maid maid, List<PaymentRecord> payments,
                                       List<TaskResponse> tasks, BookingDisplay display, CancelState cancel,
                                       Function<BookingOccurrence, VisitPhotoService.PhotosView> photos) {
        PaymentResponse latest = payments.stream()
                .max(Comparator.comparing(PaymentRecord::createdAt).thenComparing(PaymentRecord::id))
                .map(PaymentResponse::from)
                .orElse(null);
        BigDecimal refunded = payments.stream()
                .map(PaymentRecord::refundedAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BookingResponse(booking.id(), booking.maidId(), maid == null ? null : maid.name(),
                maid == null ? null : maid.locality(), booking.customerId(), booking.type(), booking.service(),
                booking.status(), booking.activeTotal(), booking.createdAt(), booking.holdExpiresAt(),
                CustomerDto.from(booking.customer()),
                booking.occurrences().stream().map(o -> OccurrenceResponse.from(o, photos.apply(o))).toList(), latest, refunded,
                booking.partnerDecision(), booking.startCode(), booking.effectiveRuleVersion(), tasks, display, cancel);
    }

    /**
     * The booking as its professional may see it: without the start code, which only the customer may know, since
     * reading it out at the door is what proves the professional is there.
     */
    public BookingResponse withoutStartCode() {
        return new BookingResponse(id, maidId, maidName, locality, customerId, type, service, status, activeTotal,
                createdAt, holdExpiresAt, customer, occurrences, latestPayment, totalRefunded, partnerDecision, null,
                ruleVersion, tasks, display, cancel);
    }
}
