package com.example.maidbooking.api.dto;

import com.example.maidbooking.application.EarningsService.Earnings;
import com.example.maidbooking.application.Job;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Earnings between two dates (inclusive). {@code jobs} lists every visit that earned something, newest
 * first: completed visits, and cancelled ones whose customer paid a late-cancellation fee.
 */
public record EarningsResponse(
        LocalDate from,
        LocalDate to,
        int commissionPercent,
        BigDecimal total,
        int completedVisits,
        List<EarningsJob> jobs) {

    /** @param status COMPLETED or CANCELLED */
    public record EarningsJob(
            String bookingId,
            String occurrenceId,
            Instant start,
            Skill service,
            String customerName,
            BigDecimal amountPaid,
            BigDecimal refunded,
            BigDecimal payout,
            String status,
            BigDecimal tip,
            BigDecimal boost,
            BigDecimal commission) {

        static EarningsJob from(Job job) {
            var customer = job.booking().customer();
            return new EarningsJob(job.booking().id(), job.occurrence().id(), job.occurrence().slot().start(),
                    job.booking().service(), customer == null ? null : customer.name(), job.amountPaid(),
                    job.refunded(), job.payout(), Earnings.statusOf(job),
                    "COMPLETED".equals(Earnings.statusOf(job)) ? job.occurrence().tip() : BigDecimal.ZERO,
                    "COMPLETED".equals(Earnings.statusOf(job)) ? job.occurrence().boost() : BigDecimal.ZERO,
                    job.kept().subtract(job.payout()).max(BigDecimal.ZERO));
        }
    }

    public static EarningsResponse from(Earnings earnings) {
        return new EarningsResponse(earnings.from(), earnings.to(), earnings.commissionPercent(), earnings.total(),
                earnings.completedVisits(), earnings.jobs().stream().map(EarningsJob::from).toList());
    }
}
