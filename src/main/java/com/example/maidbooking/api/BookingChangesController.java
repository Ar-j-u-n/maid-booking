package com.example.maidbooking.api;

import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.application.BookingChanges;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.LocationIntegrity;
import com.example.maidbooking.application.ExtensionService;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.RecoveryService;
import com.example.maidbooking.application.RescheduleService;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import java.time.Instant;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Changing a booking after it is made. The customer moves a visit, asks for more time during one, and chooses what
 * happens after a visit we couldn't serve; the professional says they're on their way and have arrived, and answers
 * requests for more time; an admin cancels for the company. {@code GET .../changes} says what is allowed now. Only the
 * booking's customer, its professional and admins get anywhere ({@link Ownership}).
 */
@RestController
@RequestMapping("/api/v1")
public class BookingChangesController {

    /** {@code method} and {@code details}: how to pay when the new time costs more. */
    public record RescheduleRequest(Instant start, PaymentMethod method, Map<String, String> details) {
    }

    public record ExtensionRequest(Integer minutes, PaymentMethod method, Map<String, String> details) {
    }

    /** {@code start} only for NEW_TIME. */
    public record RecoveryRequest(Recovery.Choice choice, Instant start) {
    }

    public record CompanyCancellationRequest(String reason) {
    }

    public record CompanyCancellationResponse(BookingResponse booking, BookingChanges.RecoveryView recovery) {
    }

    private final BookingChanges changes;
    private final BookingResponses responses;
    private final Ownership ownership;
    private final LocationIntegrity integrity;
    private final BookingService bookings;

    public BookingChangesController(BookingChanges changes, BookingResponses responses, Ownership ownership,
                                    LocationIntegrity integrity, BookingService bookings) {
        this.integrity = integrity;
        this.bookings = bookings;
        this.changes = changes;
        this.responses = responses;
        this.ownership = ownership;
    }

    /** What the booking allows now. A professional sees their progress and requests for more time only. */
    @Access(Access.Level.SIGNED_IN)
    @GetMapping("/bookings/{bookingId}/changes")
    public BookingChanges.View changes(@PathVariable String bookingId,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return changes.view(bookingId, me == null || !me.is(Role.PARTNER));
    }

    // ---- Moving a visit (customers) --------------------------------------------------------------------------------

    @Access(Access.Level.CUSTOMER)
    @GetMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/reschedule/times")
    public RescheduleService.Times rescheduleTimes(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                                   @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return changes.reschedules().times(bookingId, occurrenceId);
    }

    @Access(Access.Level.CUSTOMER)
    @GetMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/reschedule/quote")
    public RescheduleService.Quote rescheduleQuote(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant start,
                                                   @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return changes.reschedules().quote(bookingId, occurrenceId, start);
    }

    /** 200 with the booking as moved; a repeat with the same key: 200 + Idempotent-Replayed, nothing moved twice. */
    @Access(Access.Level.CUSTOMER)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/reschedule")
    public ResponseEntity<BookingResponse> reschedule(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                                      @RequestHeader(BookingController.IDEMPOTENCY_KEY) String key,
                                                      @RequestBody RescheduleRequest request,
                                                      @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        Idempotent<Booking> outcome = changes.reschedules().reschedule(new RescheduleService.Command(bookingId,
                occurrenceId, request.start(), request.method(), request.details()), new IdempotencyKey(key));
        // Audited by the service (VISIT_RESCHEDULED), with the old and new time and who comes.
        return respond(responses.of(outcome.value()), outcome.replayed(), HttpStatus.OK);
    }

    // ---- On the way (professionals) --------------------------------------------------------------------------------

    /**
     * Optional body: where the phone is ({@code lat}, {@code lng}, {@code accuracyMeters}, {@code mocked}). A reading
     * the phone calls mocked is recorded or refused (409 MOCK_LOCATION) as {@code visit-integrity} says.
     */
    @Access(Access.Level.PARTNER)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/on-the-way")
    public BookingChanges.View onTheWay(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                        @RequestBody(required = false) TrackingController.LocationRequest location,
                                        @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        integrity.check(me, LocationIntegrity.Action.ON_THE_WAY, bookings.get(bookingId), occurrenceId,
                TrackingController.LocationRequest.readingOf(location));
        changes.progress().onTheWay(bookingId, occurrenceId);
        return changes.view(bookingId, false);
    }

    /**
     * Optional body as for "On my way". A mocked reading, or one far from the address's map point, is recorded or
     * refused (409 MOCK_LOCATION, TOO_FAR_TO_ARRIVE; LOCATION_NEEDED without one) as {@code visit-integrity} says.
     */
    @Access(Access.Level.PARTNER)
    @Integrity(IntegrityAction.PARTNER_ARRIVED)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/arrived")
    public BookingChanges.View arrived(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                       @RequestBody(required = false) TrackingController.LocationRequest location,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        integrity.check(me, LocationIntegrity.Action.ARRIVED, bookings.get(bookingId), occurrenceId,
                TrackingController.LocationRequest.readingOf(location));
        changes.progress().arrived(bookingId, occurrenceId);
        return changes.view(bookingId, false);
    }

    // ---- More time (customer asks and pays; professional answers) ---------------------------------------------------

    /** 201 with the request, paid; a repeat with the same key: 200 + Idempotent-Replayed, charged once. */
    @Access(Access.Level.CUSTOMER)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/extensions")
    public ResponseEntity<BookingChanges.View> extend(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                                      @RequestHeader(BookingController.IDEMPOTENCY_KEY) String key,
                                                      @RequestBody ExtensionRequest request,
                                                      @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        Idempotent<Extension> outcome = changes.extensions().request(new ExtensionService.Command(bookingId,
                occurrenceId, request.minutes() == null ? 0 : request.minutes(), request.method(), request.details()),
                new IdempotencyKey(key));
        return respond(changes.view(bookingId, true), outcome.replayed(), HttpStatus.CREATED);
    }

    @Access(Access.Level.PARTNER)
    @PostMapping("/bookings/{bookingId}/extensions/{extensionId}/acceptance")
    public BookingChanges.View acceptExtension(@PathVariable String bookingId, @PathVariable String extensionId,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        changes.extensions().accept(bookingId, extensionId);
        return changes.view(bookingId, false);
    }

    @Access(Access.Level.PARTNER)
    @PostMapping("/bookings/{bookingId}/extensions/{extensionId}/decline")
    public BookingChanges.View declineExtension(@PathVariable String bookingId, @PathVariable String extensionId,
                                                @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        changes.extensions().decline(bookingId, extensionId);
        return changes.view(bookingId, false);
    }

    // ---- After a visit we couldn't serve (customers) ---------------------------------------------------------------

    @Access(Access.Level.CUSTOMER)
    @GetMapping("/bookings/{bookingId}/recovery/times")
    public RecoveryService.Times recoveryTimes(@PathVariable String bookingId,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return changes.recoveries().times(bookingId);
    }

    /** The customer's choice; choosing the same again is harmless, another choice is 409 RECOVERY_SETTLED. */
    @Access(Access.Level.CUSTOMER)
    @PostMapping("/bookings/{bookingId}/recovery")
    public BookingChanges.View recover(@PathVariable String bookingId, @RequestBody RecoveryRequest request,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        changes.recoveries().choose(bookingId, request.choice(), request.start());
        return changes.view(bookingId, true);
    }

    // ---- Admins ----------------------------------------------------------------------------------------------------

    /**
     * Cancels every visit still to come for the company: the customer then chooses a new time, a refund or Money, as
     * when a professional can't make it. 409 NOTHING_TO_CANCEL when nothing is left.
     */
    @Access(Access.Level.ADMIN)
    @Area(AdminArea.BOOKINGS)
    @PostMapping("/admin/bookings/{bookingId}/company-cancellation")
    public CompanyCancellationResponse cancelForCompany(@PathVariable String bookingId,
                                                        @RequestBody CompanyCancellationRequest request,
                                                        @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        RecoveryService.CompanyCancellation result = changes.recoveries().cancelForCompany(me, bookingId,
                request.reason());
        BookingChanges.View view = changes.view(bookingId, true);
        return new CompanyCancellationResponse(responses.of(result.booking()), view.recovery());
    }

    private static <T> ResponseEntity<T> respond(T body, boolean replayed, HttpStatus fresh) {
        if (replayed) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(body);
        }
        return ResponseEntity.status(fresh).body(body);
    }
}
