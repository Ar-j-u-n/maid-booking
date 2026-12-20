package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.SupportService;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.support.CaseStatus;
import com.example.maidbooking.domain.support.Outcome;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The support team's queue: every report, and settling one. Never shows a booking's start code. */
@RestController
@Access(Access.Level.ADMIN)
@Area(AdminArea.SUPPORT_CASES)
public class AdminSupportController {

    /**
     * A report with what is needed to decide it: {@code paid} for the visit, {@code refundable} (0 once refunded),
     * {@code visitValue} (what a repeat visit is worth), {@code damageLeft} of the booking's damage cover, and the
     * visit's before and after {@code photos} with the stamp's facts (what was there before, and how it was left).
     */
    public record AdminCaseResponse(SupportController.CaseResponse report, String customerName, String customerMobile,
                                    String professionalName, BigDecimal paid, BigDecimal refundable,
                                    BigDecimal visitValue, BigDecimal damageLeft, VisitPhotoService.PhotosView photos) {

        static AdminCaseResponse of(SupportService.AdminCase c, VisitPhotoService.PhotosView photos) {
            return new AdminCaseResponse(SupportController.CaseResponse.of(c.view()), c.customerName(),
                    c.customerMobile(), c.professionalName(), c.paid(), c.refundable(), c.visitValue(),
                    c.damageLeft(), photos);
        }
    }

    /**
     * {@code amount}: rupees (left out: a full refund, or the claim within the cover). {@code refundTo}: for a REFUND
     * (left out: where the customer asked). {@code note}: to the customer; required to turn a report down (NONE).
     */
    public record DecisionRequest(Outcome outcome, BigDecimal amount, RefundDestination refundTo, String note) {
    }

    private final SupportService support;
    private final VisitPhotoService photos;
    private final BookingService bookings;

    public AdminSupportController(SupportService support, VisitPhotoService photos, BookingService bookings) {
        this.support = support;
        this.photos = photos;
        this.bookings = bookings;
    }

    @GetMapping("/api/v1/admin/support")
    public List<AdminCaseResponse> all(@RequestParam(required = false) CaseStatus status,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                       Principal me) {
        return support.all(me, status).stream().map(this::response).toList();
    }

    /** Settles an open report. 409 CASE_CLOSED, ALREADY_REFUNDED; 400 with the field for a bad amount or note. */
    @PostMapping("/api/v1/admin/support/{caseId}/decision")
    public AdminCaseResponse decide(@PathVariable String caseId, @RequestBody DecisionRequest request,
                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                    Principal me) {
        return response(support.decide(me, caseId, new SupportService.Decision(request.outcome(),
                request.amount(), request.refundTo(), request.note())));
    }

    private AdminCaseResponse response(SupportService.AdminCase c) {
        var report = c.view().supportCase();
        return AdminCaseResponse.of(c, photos.view(bookings.get(report.bookingId()), report.occurrenceId(),
                VisitPhotoService.Audience.ADMIN));
    }
}
