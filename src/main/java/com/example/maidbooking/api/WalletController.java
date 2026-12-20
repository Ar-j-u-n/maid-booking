package com.example.maidbooking.api;

import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.api.dto.AdjustmentRequest;
import com.example.maidbooking.api.dto.ReferralCodeRequest;
import com.example.maidbooking.api.dto.TopUpRequest;
import com.example.maidbooking.api.dto.WalletResponse;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.Idempotent;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.WalletService;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.wallet.Wallet;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The customer's balance, top-ups and referral, and for admins any account's balance and corrections.
 * A signed-in customer always gets their own balance; {@code customerId} is read only when sign-in isn't
 * enforced (development) or by an admin.
 */
@RestController
@Access(Access.Level.CUSTOMER)
public class WalletController {

    private final WalletService wallets;
    private final AuditTrail audit;

    public WalletController(WalletService wallets, AuditTrail audit) {
        this.wallets = wallets;
        this.audit = audit;
    }

    @GetMapping("/api/v1/wallet")
    public WalletResponse wallet(@RequestParam(required = false) String customerId,
                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return response(wallets.wallet(accountOf(me, customerId)));
    }

    /** 201 with the new balance; a repeat of the same top-up with the same key is 200 + Idempotent-Replayed. */
    @Integrity(IntegrityAction.WALLET_TOP_UP)
    @PostMapping("/api/v1/wallet/top-ups")
    public ResponseEntity<WalletResponse> topUp(@RequestHeader(BookingController.IDEMPOTENCY_KEY) String key,
                                                @Valid @RequestBody TopUpRequest request,
                                                @RequestParam(required = false) String customerId,
                                                @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                Principal me) {
        String accountId = accountOf(me, customerId);
        Idempotent<Wallet> outcome = wallets.topUp(accountId, request.amount(), request.method(), request.details(),
                new IdempotencyKey(key));
        if (outcome.replayed()) {
            return ResponseEntity.ok().header(BookingController.REPLAYED, "true").body(response(outcome.value()));
        }
        audit.record(me, "WALLET_TOPPED_UP", "account", accountId, Map.of("amount", request.amount().toPlainString()));
        return ResponseEntity.status(HttpStatus.CREATED).body(response(outcome.value()));
    }

    @GetMapping("/api/v1/wallet/referral")
    public WalletService.ReferralStatus referral(@RequestParam(required = false) String customerId,
                                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                 Principal me) {
        return wallets.referral(accountOf(me, customerId));
    }

    /** A new customer uses a friend's code; answers with the balance, welcome reward included. */
    @Integrity(IntegrityAction.REFERRAL)
    @PostMapping("/api/v1/wallet/referral")
    public WalletResponse useCode(@Valid @RequestBody ReferralCodeRequest request,
                                  @RequestParam(required = false) String customerId,
                                  @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return response(wallets.useReferralCode(accountOf(me, customerId), request.code()));
    }

    @Access(Access.Level.ADMIN)
    @Area(AdminArea.MONEY)
    @GetMapping("/api/v1/admin/wallets/{accountId}")
    public WalletResponse adminWallet(@PathVariable String accountId) {
        return response(wallets.wallet(accountId));
    }

    @Access(Access.Level.ADMIN)
    @Area(AdminArea.MONEY)
    @PostMapping("/api/v1/admin/wallets/{accountId}/adjustments")
    public ResponseEntity<WalletResponse> adjust(@PathVariable String accountId,
                                                 @Valid @RequestBody AdjustmentRequest request,
                                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                 Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in as an admin to adjust a balance", "SIGN_IN_REQUIRED");
        }
        Wallet wallet = wallets.adjust(me, accountId, request.bucket(), request.amount(), request.note());
        return ResponseEntity.status(HttpStatus.CREATED).body(response(wallet));
    }

    private WalletResponse response(Wallet wallet) {
        return WalletResponse.from(wallet, wallets.rules());
    }

    private static String accountOf(Principal me, String customerId) {
        if (me != null) {
            boolean adminReading = me.role() == Role.ADMIN && customerId != null && !customerId.isBlank();
            return adminReading ? customerId : me.accountId();
        }
        if (customerId == null || customerId.isBlank()) {
            throw new UnauthorizedException("Sign in to see your balance", "SIGN_IN_REQUIRED");
        }
        return customerId;
    }
}
