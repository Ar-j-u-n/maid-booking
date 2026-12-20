package com.example.maidbooking.api;

import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.api.dto.WalletResponse;
import com.example.maidbooking.application.GiftCardService;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.WalletService;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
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
 * Gift cards: the amounts on sale and the customer's own cards (with their codes), buying one with UPI or a card
 * (simulated, once per Idempotency-Key), and adding one to Money. Admins list every card without its code.
 */
@RestController
@Access(Access.Level.CUSTOMER)
public class GiftCardController {

    /** {@code amount} in rupees; {@code details} as for a payment ({@code vpa} for UPI, {@code token} for a card). */
    public record BuyRequest(Integer amount, PaymentMethod method, Map<String, String> details) {
    }

    public record RedeemRequest(String code) {
    }

    private final GiftCardService cards;
    private final WalletService wallets;

    public GiftCardController(GiftCardService cards, WalletService wallets) {
        this.cards = cards;
        this.wallets = wallets;
    }

    @GetMapping("/api/v1/gift-cards")
    public GiftCardService.Mine mine(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                     Principal me) {
        return cards.mine(me);
    }

    /** 201 with the card and its code; the same request again with the same key is 200 + Idempotent-Replayed. */
    @Integrity(IntegrityAction.GIFT_CARD_BUY)
    @PostMapping("/api/v1/gift-cards")
    public ResponseEntity<GiftCardService.CardView> buy(@RequestHeader(BookingController.IDEMPOTENCY_KEY) String key,
                                                        @RequestBody BuyRequest request,
                                                        @RequestAttribute(value = AuthInterceptor.PRINCIPAL,
                                                                required = false) Principal me) {
        Idempotent<GiftCardService.CardView> outcome = cards.buy(me, request.amount() == null ? 0 : request.amount(),
                request.method(), request.details(), new IdempotencyKey(key));
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(outcome.value());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(outcome.value());
    }

    /**
     * Adds a card to the caller's Money and answers with the balance. 400 {@code errors.code} for a code we don't
     * know (5 an hour, then 429); 409 GIFT_CARD_USED or GIFT_CARD_EXPIRED.
     */
    @PostMapping("/api/v1/gift-cards/redeem")
    public WalletResponse redeem(@RequestBody RedeemRequest request,
                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return WalletResponse.from(cards.redeem(me, request.code()), wallets.rules());
    }

    @Access(Access.Level.ADMIN)
    @Area(AdminArea.MONEY)
    @GetMapping("/api/v1/admin/gift-cards")
    public List<GiftCardService.AdminCard> all(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        return cards.all(me);
    }
}
