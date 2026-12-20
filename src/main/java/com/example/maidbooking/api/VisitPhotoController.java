package com.example.maidbooking.api;

import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.application.VisitPhotoService.Audience;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.photo.LocationReading;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Photos of a visit ({@link VisitPhotoService}): the professional adds and removes them; the booking's customer, its
 * professional and admins list them; anyone holding a fresh link opens one. Everyone else gets 404, as if the visit
 * had no photos, so a stranger can't learn that it has.
 */
@RestController
@RequestMapping("/api/v1")
public class VisitPhotoController {

    private final VisitPhotoService photos;
    private final BookingService bookings;
    private final Ownership ownership;

    public VisitPhotoController(VisitPhotoService photos, BookingService bookings, Ownership ownership) {
        this.photos = photos;
        this.bookings = bookings;
        this.ownership = ownership;
    }

    /**
     * A photo as the raw body ({@code Content-Type} image/jpeg or image/png; the bytes are checked again), with
     * {@code kind} BEFORE or AFTER and where the phone was: {@code lat}, {@code lng}, {@code accuracyMeters} and
     * {@code mocked} (all optional; without them the photo says the location wasn't shared). The phone's maker and
     * model come from the request's device details ({@link ClientInfoFilter}). 201 with the visit's photos as the
     * professional sees them.
     */
    @Access(Access.Level.PARTNER)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/photos")
    @ResponseStatus(HttpStatus.CREATED)
    public VisitPhotoService.PhotosView upload(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                               @RequestParam(required = false) PhotoKind kind,
                                               @RequestParam(required = false) Double lat,
                                               @RequestParam(required = false) Double lng,
                                               @RequestParam(required = false) Double accuracyMeters,
                                               @RequestParam(required = false) Boolean mocked,
                                               HttpServletRequest request,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) throws IOException {
        visible(me, bookingId);
        String type = request.getContentType() == null ? "" : request.getContentType().toLowerCase(Locale.ROOT);
        if (!type.startsWith("image/jpeg") && !type.startsWith("image/png")) {
            throw ValidationException.field("photo", "Choose a JPEG or PNG photo");
        }
        int limit = photos.rules().maxBytes();
        if (request.getContentLengthLong() > limit) {
            throw ValidationException.field("photo", "Choose a photo under " + photos.rules().maxSizeLabel());
        }
        byte[] bytes;
        try (InputStream body = request.getInputStream()) {
            // One byte over the limit is enough to know it's too big, without reading the rest into memory.
            bytes = body.readNBytes(limit + 1);
        }
        return photos.upload(me, bookingId, occurrenceId, new VisitPhotoService.Upload(kind, bytes,
                LocationReading.of(lat, lng, accuracyMeters, mocked),
                ClientInfoFilter.of(request).device()));
    }

    /** Removes one of the professional's photos while its phase is open (a retake). The visit's photos after it. */
    @Access(Access.Level.PARTNER)
    @DeleteMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/photos/{photoId}")
    public VisitPhotoService.PhotosView delete(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                               @PathVariable String photoId,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        visible(me, bookingId);
        return photos.delete(me, bookingId, occurrenceId, photoId);
    }

    /** The visit's photos: every one for its customer and admins (admins with the stamp's facts), a professional's own. */
    @Access(Access.Level.SIGNED_IN)
    @GetMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/photos")
    public VisitPhotoService.PhotosView list(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                             @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                             Principal me) {
        Booking booking = visible(me, bookingId);
        booking.occurrence(occurrenceId);
        Audience audience = me != null && me.is(Role.ADMIN) ? Audience.ADMIN
                : me != null && me.is(Role.PARTNER) ? Audience.PARTNER : Audience.CUSTOMER;
        return photos.view(booking, occurrenceId, audience);
    }

    /**
     * The picture behind a link from one of the answers above: no sign-in, as image loaders send none; the link is
     * the permission. Kept privately in the phone's cache while the link lasts; never sniffed as anything else.
     */
    @Access(Access.Level.PUBLIC)
    @GetMapping("/visit-photos/{photoId}")
    public ResponseEntity<byte[]> open(@PathVariable String photoId, @RequestParam long expires,
                                       @RequestParam String signature) {
        VisitPhotoService.Picture picture = photos.open(photoId, expires, signature);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(picture.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(photos.rules().linkMinutes())).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(picture.jpeg());
    }

    /** The booking, when the caller may see it; anyone else is told it isn't there. */
    private Booking visible(Principal me, String bookingId) {
        try {
            ownership.booking(me, bookingId);
        } catch (ForbiddenException notYours) {
            throw new NotFoundException("Booking", bookingId);
        }
        return bookings.get(bookingId);
    }
}
