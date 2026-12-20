package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.AdminScheduleRequest;
import com.example.maidbooking.api.dto.MaidResponse;
import com.example.maidbooking.application.AdminService;
import com.example.maidbooking.application.PartnerReviewService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.admin.AdminArea;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviewing a professional: their ID photo and references (only for admins who review professionals; every look at
 * the photo is in the audit log), and changing their days, hours, prices and boosts with a reason.
 */
@RestController
@RequestMapping("/api/v1/admin/partners/{maidId}")
@Access(Access.Level.ADMIN)
public class AdminPartnerReviewController {

    private final PartnerReviewService review;
    private final AdminService admin;
    private final AccountResponses accountResponses;

    public AdminPartnerReviewController(PartnerReviewService review, AdminService admin,
                                        AccountResponses accountResponses) {
        this.review = review;
        this.admin = admin;
        this.accountResponses = accountResponses;
    }

    /** The ID photo's details, the references and the payout UPI ID. */
    @Area(AdminArea.DOCUMENTS)
    @GetMapping("/papers")
    public PartnerReviewService.AdminPapersView papers(@PathVariable String maidId) {
        return review.adminPapers(maidId);
    }

    /** The ID photo itself. Never cached, never sniffed as anything but the image it is. */
    @Area(AdminArea.DOCUMENTS)
    @GetMapping("/papers/id-photo")
    public ResponseEntity<byte[]> idPhoto(@PathVariable String maidId,
                                          @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                          Principal me) {
        PartnerReviewService.Photo photo = review.idPhoto(me, maidId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.contentType()))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"id-photo\"")
                .body(photo.bytes());
    }

    /**
     * Their working days and hours, services and prices, and whether they take boosts, under the partner app's
     * rules. Body as the partner app's schedule, plus a required {@code reason}. Their app reloads at once.
     */
    @Area(AdminArea.PROFESSIONALS)
    @PutMapping("/schedule")
    public AdminController.PartnerDetailResponse schedule(@PathVariable String maidId,
                                                          @RequestBody AdminScheduleRequest request,
                                                          @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                          Principal me) {
        review.changeSchedule(me, maidId, request.toDomain(), request.reason());
        AdminService.PartnerDetail detail = admin.partner(maidId);
        return new AdminController.PartnerDetailResponse(detail.row(), MaidResponse.forOwner(detail.maid()),
                detail.account() == null ? null : accountResponses.of(detail.account()), detail.jobs());
    }
}
