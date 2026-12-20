package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.AccountResponse;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-in for all three apps: ask for a code ({@code POST /auth/code}), then trade it for a token
 * ({@code POST /auth/verify}). Send the token as {@code Authorization: Bearer <token>}.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Access(Access.Level.PUBLIC)
public class AuthController {

    public record CodeRequest(@NotNull Role role, @NotBlank String mobile) {
    }

    public record CodeResponse(String challengeId, Instant expiresAt, Instant resendAt) {
    }

    public record VerifyRequest(@NotBlank String challengeId, @NotBlank String code) {
    }

    public record SessionResponse(String token, Instant expiresAt, boolean newAccount, AccountResponse account) {
    }

    private final AuthService auth;
    private final AccountResponses accounts;

    public AuthController(AuthService auth, AccountResponses accounts) {
        this.auth = auth;
        this.accounts = accounts;
    }

    @PostMapping("/code")
    @ResponseStatus(HttpStatus.CREATED)
    public CodeResponse code(@Valid @RequestBody CodeRequest request) {
        AuthService.CodeSent sent = auth.requestCode(request.role(), request.mobile());
        return new CodeResponse(sent.challengeId(), sent.expiresAt(), sent.resendAt());
    }

    /**
     * Opens a session for the phone the {@code X-Client-*} headers describe. A professional's sign-in may also need
     * the phone's attestation token ({@code X-Device-Attestation}, see {@code integrity.actions.partner-sign-in}).
     */
    @PostMapping("/verify")
    public SessionResponse verify(@Valid @RequestBody VerifyRequest request,
                                  @RequestAttribute(ClientInfoFilter.CLIENT) ClientInfo client,
                                  @RequestHeader(value = ClientInfoFilter.ATTESTATION, required = false)
                                  String attestation) {
        AuthService.SignedIn signedIn = auth.verify(request.challengeId(), request.code(), client, attestation);
        return new SessionResponse(signedIn.token(), signedIn.expiresAt(), signedIn.newAccount(),
                accounts.of(signedIn.account()));
    }

    /** Ends this device's session; other devices stay signed in. */
    @PostMapping("/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signOut(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Not signed in", "SIGN_IN_REQUIRED");
        }
        auth.signOut(me);
    }
}
