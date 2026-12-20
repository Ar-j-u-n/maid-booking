package com.example.maidbooking.api;

import org.springframework.web.bind.annotation.RequestAttribute;
import java.util.Map;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.api.dto.CancellationRequest;
import com.example.maidbooking.api.dto.CancellationResponse;
import com.example.maidbooking.api.dto.CreateBookingRequest;
import com.example.maidbooking.api.dto.PaymentRequest;
import com.example.maidbooking.api.dto.PaymentResponse;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.CancelCommand;
import com.example.maidbooking.application.CancellationResult;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.CancellationService;
import com.example.maidbooking.application.PayCommand;
import com.example.maidbooking.application.PaymentOutcome;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bookings")
@Access(Access.Level.CUSTOMER)
public class BookingController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    private final BookingService bookingService;
    private final PaymentService paymentService;
    private final CancellationService cancellationService;
    private final BookingResponses responses;
    private final Ownership ownership;
    private final AuditTrail audit;

    public BookingController(BookingService bookingService, PaymentService paymentService,
                             CancellationService cancellationService, BookingResponses responses,
                             Ownership ownership, AuditTrail audit) {
        this.bookingService = bookingService;
        this.paymentService = paymentService;
        this.cancellationService = cancellationService;
        this.responses = responses;
        this.ownership = ownership;
        this.audit = audit;
    }

    /**
     * Holds the slot (PENDING_PAYMENT) until {@code holdExpiresAt} for one-off bookings. With an
     * Idempotency-Key, a repeat of the same request returns the first booking: 200 + Idempotent-Replayed.
     */
    @PostMapping
    public ResponseEntity<BookingResponse> create(
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody CreateBookingRequest request,
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        String owner = me != null && me.is(Role.CUSTOMER) ? me.accountId() : request.customerId();
        Idempotent<Booking> outcome = bookingService.book(request.toDomain(owner), key(idempotencyKey));
        if (!outcome.replayed()) {
            audit.record(me, "BOOKING_CREATED", "booking", outcome.value().id(),
                    Map.of("maidId", outcome.value().maidId()));
        }
        return respond(responses.of(outcome.value()), outcome.replayed(), HttpStatus.CREATED);
    }

    /** All bookings, newest first; filter by customerId and/or maidId. */
    @GetMapping
    public List<BookingResponse> list(@RequestParam(required = false) String customerId,
                                      @RequestParam(required = false) String maidId,
                                      @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        if (me != null && me.is(Role.CUSTOMER)) {
            customerId = me.accountId();
        } else if (me != null && me.is(Role.PARTNER)) {
            customerId = null;
            maidId = me.maidId();
        }
        return bookingService.list(blankToNull(customerId), blankToNull(maidId)).stream()
                .map(responses::of)
                .toList();
    }

    @GetMapping("/{bookingId}")
    public BookingResponse get(@PathVariable String bookingId, @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return responses.of(bookingService.get(bookingId));
    }

    /** Every payment attempt for the booking, oldest first, including declined and refunded ones. */
    @GetMapping("/{bookingId}/payments")
    public List<PaymentResponse> payments(@PathVariable String bookingId, @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return paymentService.listForBooking(bookingId).stream().map(PaymentResponse::from).toList();
    }

    /** 201 for a new payment; 200 + Idempotent-Replayed: true when the key was seen before. */
    @PostMapping("/{bookingId}/payments")
    public ResponseEntity<PaymentResponse> pay(@PathVariable String bookingId,
                                               @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
                                               @Valid @RequestBody PaymentRequest request,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        PaymentOutcome outcome = paymentService.pay(new PayCommand(bookingId, request.occurrenceId(),
                request.method(), request.details(), new IdempotencyKey(idempotencyKey)));
        if (!outcome.replayed()) {
            audit.record(me, "PAYMENT_" + outcome.payment().status().name(), "booking", bookingId,
                    Map.of("paymentId", outcome.payment().id(), "method", outcome.payment().method().name(),
                            "amount", outcome.payment().amount().toPlainString()));
        }
        return respond(PaymentResponse.from(outcome.payment()), outcome.replayed(), HttpStatus.CREATED);
    }

    /** With an Idempotency-Key, a repeat returns the first result (same refunds) + Idempotent-Replayed. */
    @PostMapping("/{bookingId}/cancellations")
    public ResponseEntity<CancellationResponse> cancel(
            @PathVariable String bookingId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody CancellationRequest request,
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        Idempotent<CancellationResult> outcome = cancellationService.cancel(
                new CancelCommand(bookingId, request.scope(), request.occurrenceId(), request.refundTo()),
                key(idempotencyKey));
        if (!outcome.replayed()) {
            audit.record(me, "BOOKING_CANCELLED", "booking", bookingId,
                    Map.of("refunded", outcome.value().totalRefunded().toPlainString()));
        }
        return respond(responses.of(outcome.value()), outcome.replayed(), HttpStatus.OK);
    }

    /** What cancelling would refund now, under the booking's own rules. Changes nothing. */
    @GetMapping("/{bookingId}/cancellations/preview")
    public CancellationResponse previewCancellation(
            @PathVariable String bookingId,
            @RequestParam(required = false) CancellationScope scope,
            @RequestParam(required = false) String occurrenceId,
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        return responses.of(cancellationService.preview(new CancelCommand(bookingId, scope, occurrenceId)));
    }

    private static <T> ResponseEntity<T> respond(T body, boolean replayed, HttpStatus fresh) {
        if (replayed) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(body);
        }
        return ResponseEntity.status(fresh).body(body);
    }

    private static IdempotencyKey key(String header) {
        return header == null ? null : new IdempotencyKey(header);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
