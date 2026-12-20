package com.example.maidbooking.api;

import com.example.maidbooking.application.PartnerReviewService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.partner.ReviewPapers;
import com.example.maidbooking.domain.shared.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A professional's own review papers (an ID photo and up to two references, while their application waits or after
 * it was turned down) and the UPI ID their payouts go to.
 */
@RestController
@RequestMapping("/api/v1/partners")
@Access(Access.Level.PARTNER)
public class PartnerPapersController {

    public record ReferencesRequest(List<ReviewPapers.Reference> references) {
    }

    public record UpiRequest(String upiId) {
    }

    /** {@code upiId} is null until they add one. */
    public record UpiResponse(String upiId) {
    }

    private final PartnerReviewService review;
    private final Ownership ownership;

    public PartnerPapersController(PartnerReviewService review, Ownership ownership) {
        this.review = review;
        this.ownership = ownership;
    }

    /** What they have sent: the ID photo's details (never the file's name), the references, and whether they can change them. */
    @GetMapping("/me/papers")
    public PartnerReviewService.PapersView papers(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return review.papers(me);
    }

    /**
     * The ID photo as the raw body, Content-Type image/jpeg or image/png, at most 5 MB. The type is checked again
     * from the bytes themselves. Replaces any photo sent before. 409 APPLY_FIRST or PAPERS_LOCKED.
     */
    @PutMapping("/me/papers/id-photo")
    public PartnerReviewService.PapersView idPhoto(HttpServletRequest request,
                                                   @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                   Principal me) throws IOException {
        String type = request.getContentType() == null ? "" : request.getContentType().toLowerCase(Locale.ROOT);
        if (!type.startsWith("image/jpeg") && !type.startsWith("image/png")) {
            throw ValidationException.field("photo", "Choose a JPEG or PNG photo");
        }
        if (request.getContentLengthLong() > PartnerReviewService.MAX_PHOTO_BYTES) {
            throw ValidationException.field("photo", "Choose a photo under 5 MB");
        }
        byte[] bytes;
        try (InputStream body = request.getInputStream()) {
            // One byte over the limit is enough to know it's too big, without reading the rest into memory.
            bytes = body.readNBytes(PartnerReviewService.MAX_PHOTO_BYTES + 1);
        }
        return review.uploadIdPhoto(me, bytes);
    }

    /** Body: {"references": [{"name", "mobile"}]}, none to two people. Replaces the ones sent before. */
    @PutMapping("/me/papers/references")
    public PartnerReviewService.PapersView references(@RequestBody ReferencesRequest request,
                                                      @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                      Principal me) {
        return review.setReferences(me, request.references());
    }

    @GetMapping("/{maidId}/upi")
    public UpiResponse upi(@PathVariable String maidId,
                           @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return new UpiResponse(review.upiId(maidId));
    }

    /** Body: {"upiId": "name@bank"}. Payouts go there from now on. */
    @PutMapping("/{maidId}/upi")
    public UpiResponse setUpi(@PathVariable String maidId, @RequestBody UpiRequest request,
                              @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return new UpiResponse(review.setUpiId(me, maidId, request.upiId()));
    }
}
