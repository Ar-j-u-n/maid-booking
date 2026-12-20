package com.example.maidbooking.api;

import com.example.maidbooking.application.Words;
import com.example.maidbooking.api.dto.BookingDisplay;
import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.api.dto.CancelState;
import com.example.maidbooking.api.dto.CancellationResponse;
import com.example.maidbooking.api.dto.HandoverResponse;
import com.example.maidbooking.api.dto.TaskResponse;
import com.example.maidbooking.application.CancellationResult;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.Dispatcher;
import com.example.maidbooking.application.Labels;
import com.example.maidbooking.application.MaidService;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.application.VisitPhotoService.Audience;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Builds booking responses with what a client shows next to them: the maid's name, the payments, the tasks and the
 * booking written up for a list ({@code display}, times read in the market zone).
 */
@Component
class BookingResponses {

    private final MaidService maids;
    private final PaymentService payments;
    private final CatalogueService catalogue;
    private final VisitPhotoService photos;
    private final Clock clock;
    private final ZoneId zone;

    BookingResponses(MaidService maids, PaymentService payments, CatalogueService catalogue, VisitPhotoService photos,
                     Clock clock, @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        this.photos = photos;
        this.maids = maids;
        this.payments = payments;
        this.catalogue = catalogue;
        this.clock = clock;
        this.zone = ZoneId.of(marketZone);
    }

    /** The booking as its customer sees it (and anyone reading the customer's routes). */
    BookingResponse of(Booking booking) {
        return of(booking, Audience.CUSTOMER);
    }

    /** The booking for the admin portal: the visits' photos carry the stamp's facts. */
    BookingResponse forAdmin(Booking booking) {
        return of(booking, Audience.ADMIN);
    }

    private BookingResponse of(Booking booking, Audience audience) {
        Maid maid = maid(booking.maidId());
        List<BookingTask> tasks = catalogue.tasksOf(booking);
        return BookingResponse.from(booking, maid, payments.listForBooking(booking.id()),
                tasks.stream().map(TaskResponse::from).toList(), display(booking, maid, tasks), cancelState(booking),
                occurrence -> photos.view(booking, occurrence.id(), audience));
    }

    /** One visit's photos for its professional, for the jobs list. */
    VisitPhotoService.PhotosView partnerPhotos(Booking booking, String occurrenceId) {
        return photos.view(booking, occurrenceId, Audience.PARTNER);
    }

    /**
     * Runs the cancel rule itself (choose what would be cancelled, then cancel it in memory, nothing saved), so the
     * answer can't drift from what POST .../cancellations would do. One visit: that visit; a series: what's left.
     */
    private CancelState cancelState(Booking booking) {
        CancellationScope scope = CancellationScope.forBooking(booking);
        try {
            List<BookingOccurrence> targets = scope.select(booking, null, clock.instant());
            booking.cancel(targets.stream().map(BookingOccurrence::id).toList());
            return CancelState.ALLOWED;
        } catch (ConflictException refused) {
            return CancelState.refused(refused.code());
        }
    }

    /** For the professional who declined or gave up the job: the booking only while it is still theirs. */
    HandoverResponse of(Dispatcher.Handover handover) {
        String outcome = handover.handedOn() ? "HANDED_ON" : handover.withdrawn() ? "WITHDRAWN" : "UNCHANGED";
        BookingResponse booking = handover.handedOn() ? null : forPartner(handover.booking());
        return new HandoverResponse(outcome, booking, handover.refunds(), handover.totalRefunded());
    }

    /** The booking as its professional sees it: everything but the customer's start code, and their own photos. */
    BookingResponse forPartner(Booking booking) {
        return of(booking, Audience.PARTNER).withoutStartCode();
    }

    CancellationResponse of(CancellationResult result) {
        return new CancellationResponse(of(result.booking()), result.refunds(), result.totalRefunded());
    }

    List<TaskResponse> tasks(Booking booking) {
        return catalogue.tasksOf(booking).stream().map(TaskResponse::from).toList();
    }

    private BookingDisplay display(Booking booking, Maid maid, List<BookingTask> tasks) {
        String title = tasks.size() > 1
                ? Words.say("booking.display.title.more", "name", tasks.get(0).name(), "count", tasks.size() - 1)
                : tasks.get(0).name();
        int minutes = tasks.stream().mapToInt(BookingTask::minutes).sum();
        String subtitle = Words.say("booking.display.subtitle", "name", shortName(maid),
                "minutes", Labels.minutes(minutes));
        Instant now = clock.instant();
        BookingOccurrence shown = booking.occurrences().stream()
                .filter(o -> o.isActive() && !o.hasEndedBy(now))
                .min(Comparator.comparing(o -> o.slot().start()))
                .orElse(booking.occurrences().get(0));
        ZonedDateTime start = shown.slot().start().atZone(zone);
        String when = Words.say("booking.display.when", "day", Labels.day(start.toLocalDate(),
                now.atZone(zone).toLocalDate()), "time", Labels.time(start.toLocalTime()));
        return new BookingDisplay(title, subtitle, when, statusLabel(booking, shown), catalogue.imageOf(booking),
                Labels.reference(booking.id()), note(booking, maid));
    }

    /** What happened when the booking was handed on, while it matters: until it's accepted, or why it was refunded. */
    private String note(Booking booking, Maid maid) {
        if (booking.partnerDecision() == PartnerDecision.DECLINED) {
            return Words.say("booking.display.note.withdrawn");
        }
        if (booking.partnerDecision() != PartnerDecision.PENDING) {
            return null;
        }
        return booking.dispatch().previous()
                .map(previous -> Words.say("booking.display.note.handedOn", "before", firstName(maid(previous)),
                        "now", firstName(maid)))
                .orElse(null);
    }

    private static String firstName(Maid maid) {
        return maid == null ? Words.say("booking.display.yourProfessional") : maid.name().trim().split("\\s+")[0];
    }

    private static String statusLabel(Booking booking, BookingOccurrence shown) {
        if (booking.partnerDecision() == PartnerDecision.DECLINED) {
            return Words.say("booking.label.withdrawn");
        }
        return switch (booking.status()) {
            case PENDING_PAYMENT -> Words.say("booking.label.pendingPayment");
            case EXPIRED -> Words.say("booking.label.expired");
            case CANCELLED -> Words.say("booking.label.cancelled");
            case CONFIRMED -> {
                if (shown.visitStatus() == VisitStatus.IN_PROGRESS) {
                    yield Words.say("booking.label.inProgress");
                }
                if (booking.occurrences().stream().filter(o -> o.status() == OccurrenceStatus.CONFIRMED)
                        .allMatch(o -> o.visitStatus() == VisitStatus.COMPLETED)) {
                    yield Words.say("booking.label.completed");
                }
                yield Words.say(booking.partnerDecision() == PartnerDecision.ACCEPTED
                        ? "booking.label.confirmed" : "booking.label.booked");
            }
        };
    }

    /** "Priya S": first name and the first letter of the last. */
    private static String shortName(Maid maid) {
        if (maid == null) {
            return Words.say("booking.display.yourProfessional");
        }
        String[] parts = maid.name().trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[0] + " " + parts[parts.length - 1].charAt(0);
    }

    private Maid maid(String maidId) {
        try {
            return maids.get(maidId);
        } catch (NotFoundException e) {
            return null;
        }
    }
}
