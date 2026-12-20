package com.example.maidbooking.domain.shared;

/** 403: signed in, but this account may not do this (wrong role, or someone else's record). */
public class ForbiddenException extends DomainException {

    private final String code;

    public ForbiddenException(String message, String code) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
