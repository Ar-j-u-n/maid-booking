package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * "On my way" and "I've arrived", tapped by the professional before they start the visit with the customer's code.
 * The customer sees each step at once (the booking's live event). Only for an accepted, paid visit that hasn't started
 * (NOT_ACCEPTED, NOT_PAID, ALREADY_CANCELLED, VISIT_STARTED), from {@link BookingChangeRules#onTheWayFrom()} before it
 * starts (TOO_EARLY) until it ends (ALREADY_ENDED). Tapping a step again changes nothing.
 */
public final class VisitProgressService {

    private final BookingRepository bookings;
    private final BookingChangeStore store;
    private final MaidLockManager locks;
    private final BookingChangeRules changeRules;
    private final Consumer<Booking> notify;
    private final Clock clock;
    private final ZoneId zone;

    VisitProgressService(BookingRepository bookings, BookingChangeStore store, MaidLockManager locks,
                         BookingChangeRules changeRules, Consumer<Booking> notify, Clock clock, ZoneId zone) {
        this.bookings = bookings;
        this.store = store;
        this.locks = locks;
        this.changeRules = changeRules;
        this.notify = notify;
        this.clock = clock;
        this.zone = zone;
    }

    public VisitProgress onTheWay(String bookingId, String occurrenceId) {
        return step(bookingId, occurrenceId, "VISIT_ON_THE_WAY", p -> p.onTheWay(clock.instant()));
    }

    public VisitProgress arrived(String bookingId, String occurrenceId) {
        return step(bookingId, occurrenceId, "VISIT_ARRIVED", p -> p.arrived(clock.instant()));
    }

    /** The current professional's progress to this visit; someone the booking was taken from doesn't count. */
    public VisitProgress of(Booking booking, BookingOccurrence occurrence) {
        return store.progress(occurrence.id()).filter(p -> p.belongsTo(booking.maidId()))
                .orElse(VisitProgress.none(occurrence.id(), booking.id(), booking.maidId()));
    }

    private VisitProgress step(String bookingId, String occurrenceId, String action, UnaryOperator<VisitProgress> next) {
        Booking first = find(bookingId);
        VisitProgress[] changed = new VisitProgress[2];
        Booking booking = locks.withLock(first.maidId(), () -> {
            Instant now = clock.instant();
            Booking current = find(bookingId).expireLapsedHolds(now);
            BookingOccurrence occurrence = current.occurrence(occurrenceId);
            require(current, occurrence, now);
            VisitProgress before = of(current, occurrence);
            VisitProgress after = next.apply(before);
            changed[0] = before;
            changed[1] = after == before ? before : store.save(after);
            return current;
        });
        if (changed[1] != changed[0]) {
            notify.accept(booking);
        }
        return changed[1];
    }

    private void require(Booking booking, BookingOccurrence occurrence, Instant now) {
        if (occurrence.status() == OccurrenceStatus.CANCELLED || occurrence.status() == OccurrenceStatus.EXPIRED) {
            throw new InvalidStateTransitionException("This visit is cancelled", "ALREADY_CANCELLED");
        }
        if (booking.partnerDecision() != PartnerDecision.ACCEPTED) {
            throw new InvalidStateTransitionException("Accept the job first", "NOT_ACCEPTED");
        }
        if (occurrence.status() != OccurrenceStatus.CONFIRMED) {
            throw new InvalidStateTransitionException("This visit isn't paid yet", "NOT_PAID");
        }
        if (occurrence.visitStatus() != VisitStatus.SCHEDULED) {
            throw new InvalidStateTransitionException("This visit has already started", "VISIT_STARTED");
        }
        Instant from = occurrence.slot().start().minus(changeRules.onTheWayFrom());
        if (now.isBefore(from)) {
            throw new ConflictException("You can say you're on your way from "
                    + Labels.time(from.atZone(zone).toLocalTime()), "TOO_EARLY");
        }
        if (occurrence.hasEndedBy(now)) {
            throw new InvalidStateTransitionException("This visit's time is over", "ALREADY_ENDED");
        }
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    /** The progress records of a booking, for admins and tests. */
    public Optional<VisitProgress> stored(String occurrenceId) {
        return store.progress(occurrenceId);
    }
}
