package com.example.maidbooking.domain.shared;

import java.time.Duration;

/** 429: asked too often; try again after {@link #retryAfter()}. */
public class RateLimitedException extends DomainException {

    private final Duration retryAfter;

    public RateLimitedException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
