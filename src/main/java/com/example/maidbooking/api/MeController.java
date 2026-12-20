package com.example.maidbooking.api;

import com.example.maidbooking.api.dto.AccountResponse;
import com.example.maidbooking.application.AccountService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in account, for every app: read and edit the profile, see what deleting would do, and delete.
 */
@RestController
@RequestMapping("/api/v1/me")
@Access(Access.Level.SIGNED_IN)
public class MeController {

    public record ProfileRequest(String name, String email) {
    }

    public record DeleteRequest(String confirm) {
    }

    private final AccountService accounts;
    private final AccountResponses responses;

    public MeController(AccountService accounts, AccountResponses responses) {
        this.accounts = accounts;
        this.responses = responses;
    }

    @GetMapping
    public AccountResponse me(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return responses.of(accounts.get(require(me).accountId()));
    }

    @PatchMapping
    public AccountResponse update(@RequestBody ProfileRequest request,
                                  @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return responses.of(accounts.updateProfile(require(me), request.name(), request.email()));
    }

    /** What deleting would remove and keep, and anything that has to be sorted out first. */
    @GetMapping("/deletion")
    public AccountService.DeletionCheck deletion(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return accounts.deletionCheck(require(me).accountId());
    }

    /** Body: {"confirm": "DELETE"}. Signs the account out everywhere. */
    @DeleteMapping
    public AccountResponse delete(@RequestBody DeleteRequest request,
                                  @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        Principal principal = require(me);
        return responses.of(accounts.delete(principal, principal.accountId(), request.confirm(), null));
    }

    private static Principal require(Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in to continue", "SIGN_IN_REQUIRED");
        }
        return me;
    }
}
