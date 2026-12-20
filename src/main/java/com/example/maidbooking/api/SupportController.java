package com.example.maidbooking.api;

import com.example.maidbooking.application.HelpService;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.SupportService;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.support.CaseStatus;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Help: questions and answers for everyone; for a customer, their reports, their refunds and reporting a problem
 * with a visit (a complaint, a damage claim, or an instant refund when the professional didn't come, did other work or
 * didn't finish).
 */
@RestController
@Access(Access.Level.CUSTOMER)
public class SupportController {

    /** A report. {@code resolution} is null while it is OPEN. */
    public record CaseResponse(String id, String bookingId, String occurrenceId, String title, Instant visitStart,
                               SupportKind kind, CaseStatus status, String description, BigDecimal claimAmount,
                               RefundDestination refundTo, Instant openedAt, ResolutionResponse resolution) {

        static CaseResponse of(SupportService.CaseView view) {
            SupportCase c = view.supportCase();
            var r = c.resolution();
            return new CaseResponse(c.id(), c.bookingId(), c.occurrenceId(), view.title(), view.visitStart(),
                    c.kind(), c.status(), c.description(), c.claimAmount(), c.refundTo(), c.openedAt(),
                    r == null ? null : new ResolutionResponse(r.outcome(), r.amount(), r.refundTo(), r.note(),
                            r.resolvedAt(), r.automatic()));
        }
    }

    /** {@code automatic}: an instant refund, settled when it was reported. */
    public record ResolutionResponse(Outcome outcome, BigDecimal amount, RefundDestination refundTo, String note,
                                     Instant resolvedAt, boolean automatic) {
    }

    public record VisitResponse(String bookingId, String occurrenceId, String title, Instant start,
                                List<SupportKind> options) {

        static VisitResponse of(SupportService.VisitOptions v) {
            return new VisitResponse(v.bookingId(), v.occurrenceId(), v.title(), v.start(), v.options());
        }
    }

    public record RefundResponse(String bookingId, String title, BigDecimal amount, RefundDestination to,
                                 PaymentMethod method, Instant at, Instant expectedBy, boolean arrived,
                                 SupportService.RefundReason reason, SupportKind kind) {

        static RefundResponse of(SupportService.RefundLine l) {
            return new RefundResponse(l.bookingId(), l.title(), l.amount(), l.to(), l.method(), l.at(),
                    l.expectedBy(), l.arrived(), l.reason(), l.kind());
        }
    }

    /** The numbers the Help page quotes. */
    public record PolicyResponse(int reportHours, BigDecimal damageCover, int refundDays) {
    }

    /** {@code instantRefunds}: an instant kind would be refunded at once now. */
    public record MineResponse(List<CaseResponse> cases, List<RefundResponse> refunds, List<VisitResponse> recent,
                               PolicyResponse policy, boolean instantRefunds) {
    }

    public record BookingSupportResponse(List<CaseResponse> cases, List<VisitResponse> visits,
                                         boolean instantRefunds, PolicyResponse policy) {
    }

    /**
     * {@code occurrenceId}: the visit (left out: the latest that has begun). {@code description}: what happened (not
     * needed for NO_SHOW). {@code claimAmount}: rupees, DAMAGE only. {@code refundTo}: ORIGINAL (default) or BALANCE.
     */
    public record ReportRequest(String occurrenceId, SupportKind kind, String description, BigDecimal claimAmount,
                                RefundDestination refundTo) {
    }

    private final SupportService support;
    private final HelpService help;
    private final Ownership ownership;

    public SupportController(SupportService support, HelpService help, Ownership ownership) {
        this.support = support;
        this.help = help;
        this.ownership = ownership;
    }

    @Access(Access.Level.PUBLIC)
    @GetMapping("/api/v1/help")
    public HelpService.HelpContent help() {
        return help.help();
    }

    @GetMapping("/api/v1/support")
    public MineResponse mine(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        SupportService.Mine mine = support.mine(me);
        return new MineResponse(mine.cases().stream().map(CaseResponse::of).toList(),
                mine.refunds().stream().map(RefundResponse::of).toList(),
                mine.recent().stream().map(VisitResponse::of).toList(), policy(), mine.instantRefunds());
    }

    @GetMapping("/api/v1/bookings/{bookingId}/support")
    public BookingSupportResponse forBooking(@PathVariable String bookingId,
                                             @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                             Principal me) {
        ownership.booking(me, bookingId);
        SupportService.BookingHelp found = support.forBooking(me, bookingId);
        return new BookingSupportResponse(found.cases().stream().map(CaseResponse::of).toList(),
                found.visits().stream().map(VisitResponse::of).toList(), found.instantRefunds(), policy());
    }

    /**
     * Reports a problem: 201 with the report (already refunded for an instant kind, while the customer has instant
     * refunds left). A repeat with the same Idempotency-Key is 200 + Idempotent-Replayed with the same report.
     * 409 NOT_REPORTABLE, TOO_LATE_TO_REPORT, ALREADY_REPORTED, ALREADY_REFUNDED, DAMAGE_NOT_COVERED.
     */
    @PostMapping("/api/v1/bookings/{bookingId}/support")
    public ResponseEntity<CaseResponse> report(@PathVariable String bookingId,
                                               @RequestHeader(value = BookingController.IDEMPOTENCY_KEY,
                                                       required = false) String key,
                                               @RequestBody ReportRequest request,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        ownership.booking(me, bookingId);
        Idempotent<SupportService.CaseView> outcome = support.report(me, new SupportService.Report(bookingId,
                request.occurrenceId(), request.kind(), request.description(), request.claimAmount(),
                request.refundTo()), key == null || key.isBlank() ? null : key);
        CaseResponse body = CaseResponse.of(outcome.value());
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(body);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    private PolicyResponse policy() {
        var p = support.policy();
        return new PolicyResponse(p.reportHours(), p.damageCover(), p.refundDays());
    }
}
