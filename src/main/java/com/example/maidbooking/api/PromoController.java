package com.example.maidbooking.api;

import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.PromoService;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Coupons a customer can use at checkout (open to everyone: signed out, only those not limited to a first visit),
 * and the Pass: what it costs, the customer's own, and buying it.
 */
@RestController
@Access(Access.Level.OPTIONAL)
public class PromoController {

    /** {@code current}: the customer's Pass while it has visits left, else null. */
    public record PassResponse(boolean onSale, int price, int visits, int validityDays, int maxMinutes, String title,
                               String caption, CurrentPass current) {
    }

    public record CurrentPass(String id, int visits, int visitsLeft, int maxMinutes, Instant purchasedAt,
                              Instant expiresAt) {
    }

    /** {@code details} as for a payment: {@code vpa} for UPI, {@code token} for a card; nothing for BALANCE. */
    public record BuyPassRequest(PaymentMethod method, Map<String, String> details) {
    }

    private final PromoService promos;

    public PromoController(PromoService promos) {
        this.promos = promos;
    }

    @GetMapping("/api/v1/coupons")
    public List<PromoService.Offer> coupons(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return promos.offers(me);
    }

    @Access(Access.Level.CUSTOMER)
    @GetMapping("/api/v1/pass")
    public PassResponse pass(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return response(promos.pass(me));
    }

    /**
     * Buys the Pass: 201 with it; a repeat with the same Idempotency-Key is 200 + Idempotent-Replayed and charges
     * nothing. 409 PASS_ALREADY_ACTIVE, PASS_UNAVAILABLE or PAYMENT_DECLINED.
     */
    @Access(Access.Level.CUSTOMER)
    @PostMapping("/api/v1/pass")
    public ResponseEntity<PassResponse> buy(@RequestHeader(BookingController.IDEMPOTENCY_KEY) String key,
                                            @RequestBody BuyPassRequest request,
                                            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                            Principal me) {
        Idempotent<PromoService.PassStatus> outcome = promos.buyPass(me, request.method(), request.details(),
                new IdempotencyKey(key));
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(response(outcome.value()));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response(outcome.value()));
    }

    private static PassResponse response(PromoService.PassStatus status) {
        var terms = status.terms();
        var current = status.current();
        return new PassResponse(terms.enabled(), terms.price(), terms.visits(), terms.validityDays(),
                terms.maxMinutes(), status.title(), status.caption(),
                current == null ? null : new CurrentPass(current.pass().id(), current.pass().visits(),
                        current.visitsLeft(), current.pass().maxMinutes(), current.pass().purchasedAt(),
                        current.pass().expiresAt()));
    }
}
