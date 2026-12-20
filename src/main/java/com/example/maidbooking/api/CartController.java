package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.CartService;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The cart: the bill (optional sign-in), the times on offer (optional sign-in) and booking it (customers). The app
 * keeps only {@code items: [{serviceId, minutes}]}; every price, label and rule comes from here.
 */
@RestController
@RequestMapping("/api/v1/cart")
@Access(Access.Level.OPTIONAL)
public class CartController {

    /**
     * {@code mode}: INSTANT (default) or SCHEDULED with {@code start}; {@code tip} in whole rupees. Signed in as a
     * customer: {@code coupon} to try a code, {@code usePass} to take the services off their Pass. {@code repeat}:
     * weekly visits (1, 2, 4 or 8; scheduled only).
     */
    public record QuoteRequest(String city, List<CartService.Item> items, CartService.Mode mode,
                               OffsetDateTime start, BigDecimal tip, String coupon, Boolean usePass, Integer repeat,
                               String preferredMaidId) {
    }

    public record SlotsRequest(String city, String area, List<CartService.Item> items) {
    }

    /**
     * {@code boost}: true when the customer agrees to the boost the quote showed (see BOOST_NEEDED). {@code coupon},
     * {@code usePass} and {@code repeat} as for the quote; a coupon or Pass that can't be used is a 400 on that
     * field. A weekly booking's visits are each paid at checkout (pay without an {@code occurrenceId}).
     */
    public record CartBookingRequest(String addressId, String city, List<CartService.Item> items,
                                     CartService.Mode mode, OffsetDateTime start, BigDecimal tip, Boolean boost,
                                     String coupon, Boolean usePass, Integer repeat, String preferredMaidId) {
    }

    private final CartService cart;
    private final BookingResponses responses;
    private final AuditTrail audit;

    public CartController(CartService cart, BookingResponses responses, AuditTrail audit) {
        this.cart = cart;
        this.responses = responses;
        this.audit = audit;
    }

    /** The bill, line by line; {@code problem} says why the cart can't be booked as it is. */
    @PostMapping("/quote")
    public CartService.QuoteView quote(@RequestBody QuoteRequest request,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                       Principal me) {
        return cart.quote(me, new CartService.Ask(request.city(), request.items(), request.mode(),
                request.start() == null ? null : request.start().toInstant(), request.tip(), request.coupon(),
                request.usePass(), request.repeat(), request.preferredMaidId()));
    }

    /** Instant, and the times when at least one professional who can do every item is free. */
    @PostMapping("/slots")
    public CartService.SlotsView slots(@RequestBody SlotsRequest request) {
        return cart.slots(request.city(), request.area(), request.items());
    }

    /**
     * Books the cart at one of the customer's addresses; the server picks the professional. 201 with the booking
     * (unpaid, held as usual); with an Idempotency-Key a repeat returns it again (200, Idempotent-Replayed). 409
     * NO_PROFESSIONAL when nobody is free any more; 409 BOOST_NEEDED when only a boost would find someone and
     * {@code boost} isn't true.
     */
    @Access(Access.Level.CUSTOMER)
    @PostMapping("/bookings")
    public ResponseEntity<BookingResponse> book(
            @RequestHeader(value = BookingController.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody CartBookingRequest request,
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        Idempotent<Booking> outcome = cart.book(me, new CartService.BookRequest(request.addressId(), request.city(),
                        request.items(), request.mode(), request.start() == null ? null : request.start().toInstant(),
                        request.tip(), request.boost(), request.coupon(), request.usePass(), request.repeat(),
                        request.preferredMaidId()),
                idempotencyKey == null ? null : new IdempotencyKey(idempotencyKey));
        Booking booking = outcome.value();
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(responses.of(booking));
        }
        audit.record(me, "BOOKING_CREATED", "booking", booking.id(),
                Map.of("maidId", booking.maidId(), "tasks", String.valueOf(booking.tasks().size()),
                        "visits", String.valueOf(booking.occurrences().size())));
        return ResponseEntity.status(HttpStatus.CREATED).body(responses.of(booking));
    }
}
