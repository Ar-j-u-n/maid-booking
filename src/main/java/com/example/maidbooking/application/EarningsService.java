package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/**
 * What a professional has earned: every completed visit, plus every cancelled one where the customer was
 * charged a late-cancellation fee (payout above 0), each after commission. Dates are read in the market zone.
 */
public final class EarningsService {

    static final int DEFAULT_DAYS_BACK = 30;
    static final int DEFAULT_DAYS_AHEAD = 7;

    private final PartnerJobService jobs;
    private final Clock clock;
    private final ZoneId marketZone;

    public EarningsService(PartnerJobService jobs, Clock clock, ZoneId marketZone) {
        this.jobs = jobs;
        this.clock = clock;
        this.marketZone = marketZone;
    }

    /**
     * Earnings for visits starting between {@code from} and {@code to} (inclusive, local dates). Null
     * {@code from} = 30 days before today; null {@code to} = 7 days after today. Newest visit first.
     */
    public Earnings earnings(String maidId, LocalDate from, LocalDate to) {
        LocalDate today = clock.instant().atZone(marketZone).toLocalDate();
        LocalDate first = from == null ? today.minusDays(DEFAULT_DAYS_BACK) : from;
        LocalDate last = to == null ? today.plusDays(DEFAULT_DAYS_AHEAD) : to;
        if (first.isAfter(last)) {
            throw new ValidationException("from (" + first + ") must be on or before to (" + last + ")");
        }
        List<Job> earning = jobs.jobs(maidId).stream()
                .filter(job -> {
                    LocalDate date = job.occurrence().slot().start().atZone(marketZone).toLocalDate();
                    return !date.isBefore(first) && !date.isAfter(last);
                })
                .filter(EarningsService::earns)
                .sorted(Comparator.comparing((Job job) -> job.occurrence().slot().start()).reversed()
                        .thenComparing(job -> job.occurrence().id()))
                .toList();
        BigDecimal total = earning.stream().map(Job::payout).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        int completed = (int) earning.stream().filter(EarningsService::completed).count();
        return new Earnings(first, last, jobs.commission().percent(), total, completed, earning);
    }

    static boolean completed(Job job) {
        return job.occurrence().visitStatus() == VisitStatus.COMPLETED;
    }

    private static boolean earns(Job job) {
        return completed(job)
                || (job.occurrence().status() == OccurrenceStatus.CANCELLED && job.payout().signum() > 0);
    }

    /** @param jobs the visits that earned something, newest first */
    public record Earnings(LocalDate from, LocalDate to, int commissionPercent, BigDecimal total,
                           int completedVisits, List<Job> jobs) {

        /** "COMPLETED" or "CANCELLED". */
        public static String statusOf(Job job) {
            return completed(job) ? "COMPLETED" : "CANCELLED";
        }
    }
}
