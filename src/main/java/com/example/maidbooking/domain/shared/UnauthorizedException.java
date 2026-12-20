package com.example.maidbooking.domain.shared;

/** 401: no valid sign-in for a request that needs one. */
public class UnauthorizedException extends DomainException {

    private final String code;

    public UnauthorizedException(String message, String code) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
