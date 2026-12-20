package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.VisitLocationStore;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.VisitLocation;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Following a visit to the door. The professional's app sends where they are while they're on the way
 * ({@link #share}); the customer sees how far the visit has got ({@link #tracking}), and on Home the visit that's
 * happening now or next ({@link #liveVisit}).
 *
 * <p>Privacy: a point is accepted only from the visit's current professional and only between "On my way" and "I've
 * arrived" (NOT_ON_THE_WAY otherwise). Only the latest is kept, it is forgotten as soon as the visit moves on
 * ({@link #tidy}, on every booking event) or goes stale ({@link #sweep}), and only the booking's customer sees it,
 * and only while it is fresh and the professional is still on the way. Admins see the steps, never the point.
 *
 * <p>Updates: step changes reach the apps as the booking's live event; a moving point doesn't (it would push a
 * notification every few seconds). An open map asks again every {@link TrackingRules#refreshSeconds()}.
 */
public final class VisitTracking {

    /** Where a visit has got, for the customer. */
    public enum Step { WAITING, ASSIGNED, ON_THE_WAY, ARRIVED, IN_PROGRESS, DONE, CANCELLED }

    /** One stop on the way to a finished visit, for a stepper; {@code at} when we know it. */
    public record JourneyStep(String key, String label, boolean done, boolean current, Instant at) {
    }

    public record Point(double lat, double lng) {
    }

    public record LivePoint(double lat, double lng, Double accuracyMeters, Instant recordedAt) {
    }

    /** The professional's first name; {@code null} on a booking nobody has taken yet. */
    public record Professional(String name) {
    }

    /**
     * A visit's progress for its customer. {@code location}, {@code distanceKm} and {@code etaMinutes} only while the
     * professional is on the way and their point is fresh ({@code live}); {@code home} when the address has a map
     * point.
     */
    public record Tracking(String bookingId, String occurrenceId, Step step, String title, String subtitle,
                           List<JourneyStep> steps, Point home, Professional professional, LivePoint location,
                           boolean live, Double distanceKm, Integer etaMinutes, int refreshSeconds) {
    }

    /**
     * The visit to show on the customer's Home: under way, at the door, on the way, or accepted and starting soon.
     * {@code startCode} only once the professional is on the way or at the door; {@code more} how many other visits
     * are live too.
     */
    public record LiveVisit(String bookingId, String occurrenceId, Step step, String title, String subtitle,
                            Professional professional, String startCode, Instant start, int more,
                            int refreshSeconds) {
    }

    private static final List<String> JOURNEY = List.of("ACCEPTED", "ON_THE_WAY", "ARRIVED", "STARTED", "DONE");

    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final VisitLocationStore store;
    private final VisitProgressService progress;
    private final MaidLockManager locks;
    private final TrackingRules rules;
    private final Clock clock;
    private final ZoneId zone;

    public VisitTracking(BookingRepository bookings, MaidRepository maids, VisitLocationStore store,
                         VisitProgressService progress, MaidLockManager locks, TrackingRules rules, Clock clock,
                         ZoneId zone) {
        this.bookings = bookings;
        this.maids = maids;
        this.store = store;
        this.progress = progress;
        this.locks = locks;
        this.rules = rules;
        this.clock = clock;
        this.zone = zone;
    }

    public TrackingRules rules() {
        return rules;
    }

    // ---- The professional ------------------------------------------------------------------------------------------

    /**
     * Keeps the professional's latest point for this visit. The caller is the booking's professional
     * ({@code Ownership}); under their lock, so "I've arrived" and a point can't cross.
     */
    public void share(String bookingId, String occurrenceId, double lat, double lng, Double accuracyMeters) {
        Booking first = find(bookingId);
        if (first.maidId() == null) {
            throw notOnTheWay();
        }
        locks.withLock(first.maidId(), () -> {
            Instant now = clock.instant();
            Booking booking = find(bookingId).expireLapsedHolds(now);
            BookingOccurrence occurrence = booking.occurrence(occurrenceId);
            if (step(booking, occurrence) != Step.ON_THE_WAY || occurrence.hasEndedBy(now)) {
                throw notOnTheWay();
            }
            store.save(new VisitLocation(occurrenceId, bookingId, booking.maidId(), lat, lng, accuracyMeters, now));
            return null;
        });
    }

    private static ConflictException notOnTheWay() {
        return new ConflictException("Your location is shared only between On my way and I've arrived",
                "NOT_ON_THE_WAY");
    }

    /** Forgets this booking's points whose professional is no longer on the way to them (after any change to it). */
    public void tidy(String bookingId) {
        List<VisitLocation> points = store.ofBooking(bookingId);
        if (points.isEmpty()) {
            return;
        }
        Optional<Booking> booking = bookings.findById(bookingId);
        for (VisitLocation point : points) {
            if (booking.map(b -> !stillOnTheWay(b, point)).orElse(true)) {
                store.delete(point.occurrenceId());
            }
        }
    }

    /** Forgets every stale point and every point whose visit has moved on. Returns how many. */
    public int sweep() {
        Instant now = clock.instant();
        int forgotten = 0;
        for (VisitLocation point : store.all()) {
            boolean keep = point.isFreshAt(now, rules.fresh())
                    && bookings.findById(point.bookingId()).map(b -> stillOnTheWay(b, point)).orElse(false);
            if (!keep) {
                store.delete(point.occurrenceId());
                forgotten++;
            }
        }
        return forgotten;
    }

    private boolean stillOnTheWay(Booking booking, VisitLocation point) {
        return point.maidId().equals(booking.maidId())
                && booking.occurrences().stream().anyMatch(o -> o.id().equals(point.occurrenceId())
                && step(booking, o) == Step.ON_THE_WAY);
    }

    // ---- The customer ----------------------------------------------------------------------------------------------

    /**
     * How the visit is going: {@code occurrenceId}, or when that's null the one that matters now (under way, at the
     * door, on the way, else the next, else the last). {@code forCustomer} false (admins): no live point, no code.
     */
    public Tracking tracking(String bookingId, String occurrenceId, boolean forCustomer) {
        Instant now = clock.instant();
        Booking booking = find(bookingId).expireLapsedHolds(now);
        BookingOccurrence occurrence = occurrenceId != null ? booking.occurrence(occurrenceId) : current(booking, now);
        Step step = step(booking, occurrence);
        Optional<LivePoint> point = forCustomer ? livePoint(booking, occurrence, step, now) : Optional.empty();
        Point home = home(booking.customer());
        Double km = point.isPresent() && home != null
                ? Cities.distanceKm(point.get().lat(), point.get().lng(), home.lat(), home.lng()) : null;
        Integer eta = km == null ? null : rules.etaMinutes(km);
        Copy words = words(booking, occurrence, step, eta, forCustomer);
        return new Tracking(booking.id(), occurrence.id(), step, words.title(), words.subtitle(),
                journey(booking, occurrence, step), home, new Professional(firstName(booking, step)),
                point.orElse(null), point.isPresent(), km == null ? null : oneDecimal(km), eta,
                rules.refreshSeconds());
    }

    /** The customer's visit in motion now, or soon; empty when there's none. */
    public Optional<LiveVisit> liveVisit(String customerId) {
        Instant now = clock.instant();
        record Candidate(Booking booking, BookingOccurrence occurrence, Step step) {
        }
        List<Candidate> live = new ArrayList<>();
        for (Booking stored : bookings.findAll()) {
            if (!customerId.equals(stored.customerId())) {
                continue;
            }
            Booking booking = stored.expireLapsedHolds(now);
            for (BookingOccurrence occurrence : booking.occurrences()) {
                Step step = step(booking, occurrence);
                boolean inMotion = switch (step) {
                    case IN_PROGRESS -> true;
                    case ON_THE_WAY, ARRIVED -> !occurrence.hasEndedBy(now);
                    case ASSIGNED -> !occurrence.hasEndedBy(now)
                            && !occurrence.slot().start().isAfter(now.plus(rules.soon()));
                    default -> false;
                };
                if (inMotion) {
                    live.add(new Candidate(booking, occurrence, step));
                }
            }
        }
        // Nearest the door first: under way, at the door, on the way, then coming; earliest first within each.
        return live.stream()
                .min(Comparator.comparingInt((Candidate c) -> -c.step().ordinal())
                        .thenComparing(c -> c.occurrence().slot().start()))
                .map(c -> {
                    Tracking t = tracking(c.booking().id(), c.occurrence().id(), true);
                    boolean code = c.step() == Step.ON_THE_WAY || c.step() == Step.ARRIVED;
                    return new LiveVisit(t.bookingId(), t.occurrenceId(), t.step(), t.title(), t.subtitle(),
                            t.professional(), code ? c.booking().startCode() : null, c.occurrence().slot().start(),
                            live.size() - 1, rules.refreshSeconds());
                });
    }

    // ---- How far a visit has got -----------------------------------------------------------------------------------

    private Step step(Booking booking, BookingOccurrence occurrence) {
        if (occurrence.status() == OccurrenceStatus.CANCELLED || occurrence.status() == OccurrenceStatus.EXPIRED) {
            return Step.CANCELLED;
        }
        if (occurrence.visitStatus() == VisitStatus.COMPLETED) {
            return Step.DONE;
        }
        if (occurrence.visitStatus() == VisitStatus.IN_PROGRESS) {
            return Step.IN_PROGRESS;
        }
        if (booking.maidId() == null || booking.partnerDecision() != PartnerDecision.ACCEPTED
                || occurrence.status() != OccurrenceStatus.CONFIRMED) {
            return Step.WAITING;
        }
        return switch (progress.of(booking, occurrence).step()) {
            case ARRIVED -> Step.ARRIVED;
            case ON_THE_WAY -> Step.ON_THE_WAY;
            case NONE -> Step.ASSIGNED;
        };
    }

    /** Under way, at the door or on the way; else the next not yet ended; else the last. */
    private BookingOccurrence current(Booking booking, Instant now) {
        List<BookingOccurrence> visits = booking.occurrences();
        return visits.stream()
                .filter(o -> switch (step(booking, o)) {
                    case IN_PROGRESS, ARRIVED, ON_THE_WAY -> true;
                    default -> false;
                })
                .findFirst()
                .or(() -> visits.stream()
                        .filter(o -> step(booking, o) != Step.CANCELLED && step(booking, o) != Step.DONE
                                && !o.hasEndedBy(now))
                        .min(Comparator.comparing(o -> o.slot().start())))
                .orElse(visits.get(visits.size() - 1));
    }

    /** The point to show: fresh, from the current professional, while they're on the way. */
    private Optional<LivePoint> livePoint(Booking booking, BookingOccurrence occurrence, Step step, Instant now) {
        if (step != Step.ON_THE_WAY) {
            return Optional.empty();
        }
        return store.find(occurrence.id())
                .filter(p -> p.maidId().equals(booking.maidId()) && p.isFreshAt(now, rules.fresh()))
                .map(p -> new LivePoint(p.lat(), p.lng(), p.accuracyMeters(), p.recordedAt()));
    }

    private List<JourneyStep> journey(Booking booking, BookingOccurrence occurrence, Step step) {
        VisitProgress way = progress.of(booking, occurrence);
        int reached = switch (step) {
            case DONE -> 4;
            case IN_PROGRESS -> 3;
            case ARRIVED -> 2;
            case ON_THE_WAY -> 1;
            case ASSIGNED -> 0;
            case WAITING -> -1;
            case CANCELLED -> booking.partnerDecision() == PartnerDecision.ACCEPTED
                    ? (way.arrivedAt() != null ? 2 : way.onTheWayAt() != null ? 1 : 0) : -1;
        };
        List<Instant> at = Arrays.asList(null, way.onTheWayAt(), way.arrivedAt(), occurrence.startedAt(),
                occurrence.completedAt());
        List<String> labels = List.of(Words.say("tracking.step.accepted"), Words.say("tracking.step.onTheWay"),
                Words.say("tracking.step.arrived"), Words.say("tracking.step.started"), Words.say("tracking.step.done"));
        List<JourneyStep> steps = new ArrayList<>();
        for (int i = 0; i < JOURNEY.size(); i++) {
            steps.add(new JourneyStep(JOURNEY.get(i), labels.get(i), i <= reached,
                    i == reached && step != Step.CANCELLED, i <= reached ? at.get(i) : null));
        }
        return steps;
    }

    // ---- Words -----------------------------------------------------------------------------------------------------

    private record Copy(String title, String subtitle) {
    }

    private Copy words(Booking booking, BookingOccurrence occurrence, Step step, Integer eta, boolean forCustomer) {
        String first = firstName(booking, step);
        String name = first != null ? first : Words.say("tracking.yourProfessional");
        VisitProgress way = progress.of(booking, occurrence);
        return switch (step) {
            case WAITING -> new Copy(Words.say("tracking.waiting.title"), Words.say("tracking.waiting.subtitle"));
            case ASSIGNED -> {
                var start = occurrence.slot().start().atZone(zone);
                var today = clock.instant().atZone(zone).toLocalDate();
                yield new Copy(Words.say("tracking.assigned.title", "name", name,
                        "time", Labels.time(start.toLocalTime())),
                        start.toLocalDate().equals(today) ? Words.say("tracking.assigned.subtitle")
                                : Words.say("tracking.assigned.onDay", "day", Labels.day(start.toLocalDate(), today)));
            }
            case ON_THE_WAY -> new Copy(Words.say("tracking.onTheWay.title", "name", name), eta != null
                    ? Words.say("tracking.onTheWay.eta", "minutes", eta)
                    : Words.say("tracking.onTheWay.since", "time", time(way.onTheWayAt())));
            case ARRIVED -> new Copy(Words.say("tracking.arrived.title", "name", name), forCustomer
                    ? Words.say("tracking.arrived.subtitle", "code", booking.startCode())
                    : Words.say("tracking.arrived.since", "time", time(way.arrivedAt())));
            case IN_PROGRESS -> new Copy(Words.say("tracking.inProgress.title"),
                    Words.say("tracking.inProgress.subtitle", "time", time(occurrence.slot().end())));
            case DONE -> new Copy(Words.say("tracking.done.title"),
                    Words.say("tracking.done.subtitle", "time", time(occurrence.completedAt())));
            case CANCELLED -> new Copy(Words.say("tracking.cancelled.title"),
                    Words.say("tracking.cancelled.subtitle"));
        };
    }

    private String firstName(Booking booking, Step step) {
        if (booking.maidId() == null || step == Step.WAITING) {
            return null;
        }
        return maids.findById(booking.maidId()).map(Maid::name).map(n -> n.trim().split("\\s+")[0]).orElse(null);
    }

    private String time(Instant at) {
        return at == null ? "" : Labels.time(at.atZone(zone).toLocalTime());
    }

    private static Point home(CustomerDetails customer) {
        return customer == null || customer.lat() == null ? null : new Point(customer.lat(), customer.lng());
    }

    private static double oneDecimal(double km) {
        return BigDecimal.valueOf(km).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }
}
