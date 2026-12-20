package com.example.maidbooking.api;

import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.LocationIntegrity;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.VisitTracking;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.photo.LocationReading;
import com.example.maidbooking.domain.shared.ValidationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Following a visit to the door ({@link VisitTracking}). The professional sends where they are while on the way; the
 * customer reads the visit's progress and map, and the visit to show on Home. Nothing here sends a live event: an
 * open map asks again every {@code refreshSeconds}, and step changes come as the booking's usual event.
 */
@RestController
@RequestMapping("/api/v1")
public class TrackingController {

    /**
     * Where the professional is; {@code accuracyMeters} as the phone reports it, when it does; {@code mocked} true when
     * the phone says the fix is simulated (left out: false). Also the optional body of "On my way" and "I've arrived".
     */
    public record LocationRequest(Double lat, Double lng, Double accuracyMeters, Boolean mocked) {

        /** The reading, or null for no body or one without a position. */
        static LocationReading readingOf(LocationRequest request) {
            return request == null ? null
                    : LocationReading.of(request.lat(), request.lng(), request.accuracyMeters(), request.mocked());
        }
    }

    /** {@code visit} is null when nothing is happening now or soon. */
    public record LiveVisitResponse(VisitTracking.LiveVisit visit) {
    }

    private final VisitTracking tracking;
    private final LocationIntegrity integrity;
    private final BookingService bookings;
    private final Ownership ownership;

    public TrackingController(VisitTracking tracking, LocationIntegrity integrity, BookingService bookings,
                              Ownership ownership) {
        this.tracking = tracking;
        this.integrity = integrity;
        this.bookings = bookings;
        this.ownership = ownership;
    }

    /**
     * 204. Only the visit's professional, only between "On my way" and "I've arrived" (409 NOT_ON_THE_WAY). A point the
     * phone calls mocked is recorded or refused (409 MOCK_LOCATION) as {@code visit-integrity.mocked-location.location}
     * says.
     */
    @Access(Access.Level.PARTNER)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/location")
    public ResponseEntity<Void> location(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                         @RequestBody LocationRequest request,
                                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        LocationReading reading = LocationRequest.readingOf(request);
        if (reading == null) {
            throw new ValidationException("lat and lng are required");
        }
        integrity.check(me, LocationIntegrity.Action.LOCATION, bookings.get(bookingId), occurrenceId, reading);
        tracking.share(bookingId, occurrenceId, reading.lat(), reading.lng(), reading.accuracyMeters());
        return ResponseEntity.noContent().build();
    }

    /** The signed-in customer's visit in motion now or soon, for the bar on Home. */
    @Access(Access.Level.CUSTOMER)
    @GetMapping("/me/live-visit")
    public LiveVisitResponse liveVisit(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        if (me == null || !me.is(Role.CUSTOMER)) {
            return new LiveVisitResponse(null);
        }
        return new LiveVisitResponse(tracking.liveVisit(me.accountId()).orElse(null));
    }

    /**
     * A visit's progress, home point and, while the professional is on the way, where they are. {@code occurrenceId}
     * picks the visit; without it, the one that matters now. Its customer only; an admin sees the steps alone.
     */
    @Access(Access.Level.CUSTOMER)
    @GetMapping("/bookings/{bookingId}/tracking")
    public VisitTracking.Tracking tracking(@PathVariable String bookingId,
                                           @RequestParam(required = false) String occurrenceId,
                                           @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return tracking.tracking(bookingId, occurrenceId, me == null || me.is(Role.CUSTOMER));
    }
}
