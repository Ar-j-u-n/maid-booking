package com.example.maidbooking.application;

import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What a customer can report about a visit, and when: within {@link SupportPolicy#reportHours()} of the visit, once
 * per kind, a no-show only after the arrival window, damage only while the booking's cover lasts, and instant refunds
 * only up to {@link SupportPolicy#instantRefunds()} in {@link SupportPolicy#instantRefundDays()} days.
 */
final class SupportEligibility {

    /** Why something can't be reported: the 409 code and the sentence the customer sees. */
    record Refusal(String code, String message) {
    }

    private final PaymentRepository payments;
    private final SupportCaseRepository cases;
    private final RuleBook rules;
    private final ZoneId zone;
    private final SupportPolicy policy;

    SupportEligibility(PaymentRepository payments, SupportCaseRepository cases, RuleBook rules, ZoneId zone,
                       SupportPolicy policy) {
        this.payments = payments;
        this.cases = cases;
        this.rules = rules;
        this.zone = zone;
        this.policy = policy;
    }

    List<SupportService.VisitOptions> reportable(Booking booking, List<SupportCase> reports, String title, Instant now) {
        return booking.occurrences().stream()
                .filter(o -> o.status() == OccurrenceStatus.CONFIRMED)
                .map(o -> new SupportService.VisitOptions(booking.id(), o.id(), title, o.slot().start(), options(booking, o, reports,
                        now)))
                .filter(v -> !v.options().isEmpty())
                .toList();
    }

    private List<SupportKind> options(Booking booking, BookingOccurrence occurrence, List<SupportCase> reports,
                                      Instant now) {
        List<SupportKind> out = new ArrayList<>();
        for (SupportKind kind : SupportKind.values()) {
            if (refusal(booking, occurrence, kind, reports, now) == null) {
                out.add(kind);
            }
        }
        return out;
    }

    /** Why {@code kind} can't be reported about this visit now, or null if it can. */
    Refusal refusal(Booking booking, BookingOccurrence o, SupportKind kind, List<SupportCase> reports,
                            Instant now) {
        if (o.status() != OccurrenceStatus.CONFIRMED) {
            return new Refusal("NOT_REPORTABLE", Words.say("support.onlyPaidVisitCan"));
        }
        if (now.isAfter(ended(o).plus(Duration.ofHours(policy.reportHours())))) {
            return new Refusal("TOO_LATE_TO_REPORT", Words.say("support.tooLate",
                    "hours", Labels.plural(policy.reportHours(), "hour", "hours")));
        }
        boolean reported = reports.stream().anyMatch(c -> c.occurrenceId().equals(o.id())
                && c.kind().aboutTheVisit() == kind.aboutTheVisit());
        if (reported) {
            return new Refusal("ALREADY_REPORTED", kind == SupportKind.DAMAGE
                    ? Words.say("support.youAlreadyClaimedDamage")
                    : Words.say("support.youReportedThisVisit"));
        }
        switch (kind) {
            case NO_SHOW -> {
                if (o.visitStatus() != VisitStatus.SCHEDULED) {
                    return new Refusal("NOT_REPORTABLE", Words.say("support.yourProfessionalStartedThis"));
                }
                Instant due = o.slot().start().plus(Duration.ofMinutes(arrivalWindow(booking)));
                if (now.isBefore(due)) {
                    return new Refusal("NOT_REPORTABLE", Words.say("support.canStillArrive",
                            "time", Labels.time(due.atZone(zone).toLocalTime())));
                }
            }
            case QUALITY -> {
                if (o.visitStatus() != VisitStatus.COMPLETED) {
                    return new Refusal("NOT_REPORTABLE", Words.say("support.thisCanReportedOnce"));
                }
            }
            default -> {
                if (o.visitStatus() == VisitStatus.SCHEDULED) {
                    return new Refusal("NOT_REPORTABLE", Words.say("support.thisCanReportedOnce2"));
                }
            }
        }
        if (kind == SupportKind.DAMAGE) {
            boolean coupon = booking.occurrences().stream()
                    .anyMatch(x -> x.discount() != null && x.discount().kind() == Discount.Kind.COUPON);
            if (coupon) {
                return new Refusal("DAMAGE_NOT_COVERED", Words.say("support.damageCoverDoesnApply"));
            }
            if (damageLeft(booking, reports).signum() <= 0) {
                return new Refusal("DAMAGE_NOT_COVERED", Words.say("support.thisBookingDamageCover"));
            }
        } else if (payments.findSucceededByOccurrenceId(o.id()).isEmpty()) {
            return new Refusal("ALREADY_REFUNDED", Words.say("support.thisVisitHasBeen"));
        }
        return null;
    }

    private int arrivalWindow(Booking booking) {
        return rules.forBooking(booking).slots().arrivalWindowMinutes();
    }

    /** When the visit ended: when the professional marked it done, else when its slot ended. */
    private static Instant ended(BookingOccurrence o) {
        return o.completedAt() != null ? o.completedAt() : o.slot().end();
    }

    /** The visit {@code occurrenceId}, or the latest one that has begun (the first, if none has). */
    static BookingOccurrence occurrenceFor(Booking booking, String occurrenceId, Instant now) {
        if (occurrenceId != null) {
            return booking.occurrences().stream().filter(o -> o.id().equals(occurrenceId)).findFirst()
                    .orElseThrow(() -> new NotFoundException("Visit", occurrenceId));
        }
        return booking.occurrences().stream()
                .filter(o -> o.status() == OccurrenceStatus.CONFIRMED && !o.slot().start().isAfter(now))
                .max(Comparator.comparing(o -> o.slot().start()))
                .orElse(booking.occurrences().get(0));
    }

    boolean instantRefundsLeft(String customerId, Instant now) {
        Instant since = now.minus(Duration.ofDays(policy.instantRefundDays()));
        long recent = cases.findByCustomer(customerId).stream()
                .filter(c -> c.resolution() != null && c.resolution().automatic()
                        && c.resolution().resolvedAt().isAfter(since))
                .count();
        return recent < policy.instantRefunds();
    }

    BigDecimal damageLeft(Booking booking, List<SupportCase> reports) {
        BigDecimal paidOut = reports.stream()
                .filter(c -> c.bookingId().equals(booking.id()) && c.resolution() != null
                        && c.resolution().outcome() == Outcome.DAMAGE_COVER)
                .map(c -> c.resolution().amount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return policy.damageCover().subtract(paidOut).max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN);
    }

    /** What the visit was worth before any coupon or Pass: what it costs to book again. */
    static BigDecimal visitValue(BookingOccurrence o) {
        return o.price().add(o.discount() == null ? BigDecimal.ZERO : o.discount().amount()).setScale(2,
                RoundingMode.HALF_UP);
    }
}
