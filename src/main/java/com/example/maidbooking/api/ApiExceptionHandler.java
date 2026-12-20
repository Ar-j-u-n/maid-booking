package com.example.maidbooking.api;

import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.RateLimitedException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.application.PaymentGatewayException;
import com.example.maidbooking.domain.booking.HoldExpiredException;
import com.example.maidbooking.domain.booking.SlotUnavailableException;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyConflictException;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Maps errors to RFC 7807 problem responses:
 * 400 bad input (with {@code errors: {field: message}} for a form's fields) · 404 unknown id (CITY_UNKNOWN for a place outside the city list) · 409 taken slot, expired hold, wrong status or reused Idempotency-Key
 * (with a machine-readable {@code code}, e.g. SLOT_UNAVAILABLE, HOLD_EXPIRED, ALREADY_STARTED) ·
 * 502 payment provider refused a refund · 500 anything else (logged, no internals leaked).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<ProblemDetail> validation(ValidationException e) {
        return invalid(e);
    }

    /** 400; a form's errors also go in {@code errors: {field: message}}, and the detail is the first of them. */
    private static ResponseEntity<ProblemDetail> invalid(ValidationException e) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.BAD_REQUEST, "Validation failed", e.getMessage());
        if (!e.fieldErrors().isEmpty()) {
            response.getBody().setProperty("errors", e.fieldErrors());
        }
        return response;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalidBody(MethodArgumentNotValidException e) {
        // The same {field: message} shape as every other 400; the first message for a field wins.
        Map<String, String> errors = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), String.valueOf(error.getDefaultMessage())));
        String detail = errors.isEmpty() ? "Request body has invalid fields" : errors.values().iterator().next();
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.BAD_REQUEST, "Validation failed", detail);
        response.getBody().setProperty("errors", errors);
        return response;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(HttpMessageNotReadableException e) {
        // A body that parsed but broke a domain rule while being built (e.g. a refund tier over 100%).
        for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ValidationException invalid) {
                return invalid(invalid);
            }
        }
        return problem(HttpStatus.BAD_REQUEST, "Malformed request",
                "Request body is missing or malformed (check JSON syntax, enum values and ISO-8601 dates)");
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ProblemDetail> missingHeader(MissingRequestHeaderException e) {
        return problem(HttpStatus.BAD_REQUEST, "Validation failed", "Header '" + e.getHeaderName() + "' is required");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ProblemDetail> missingParameter(MissingServletRequestParameterException e) {
        return problem(HttpStatus.BAD_REQUEST, "Validation failed",
                "Query parameter '" + e.getParameterName() + "' is required");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> typeMismatch(MethodArgumentTypeMismatchException e) {
        return problem(HttpStatus.BAD_REQUEST, "Validation failed",
                "Parameter '" + e.getName() + "' has an invalid value '" + e.getValue() + "'");
    }

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<ProblemDetail> notFound(NotFoundException e) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage());
        if (e.code() != null) {
            response.getBody().setProperty("code", e.code());
        }
        return response;
    }

    @ExceptionHandler(UnauthorizedException.class)
    ResponseEntity<ProblemDetail> unauthorized(UnauthorizedException e) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.UNAUTHORIZED, "Sign-in required", e.getMessage());
        response.getBody().setProperty("code", e.code());
        return response;
    }

    @ExceptionHandler(ForbiddenException.class)
    ResponseEntity<ProblemDetail> forbidden(ForbiddenException e) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.FORBIDDEN, "Not allowed", e.getMessage());
        response.getBody().setProperty("code", e.code());
        return response;
    }

    @ExceptionHandler(RateLimitedException.class)
    ResponseEntity<ProblemDetail> rateLimited(RateLimitedException e) {
        long seconds = Math.max(1, e.retryAfter().toSeconds());
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.TOO_MANY_REQUESTS, "Too many requests",
                e.getMessage());
        response.getBody().setProperty("retryAfterSeconds", seconds);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", String.valueOf(seconds))
                .body(response.getBody());
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<ProblemDetail> conflict(ConflictException e) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.CONFLICT, conflictTitle(e), e.getMessage());
        response.getBody().setProperty("code", e.code());
        if (e instanceof SlotUnavailableException unavailable) {
            response.getBody().setProperty("unavailableSlots",
                    unavailable.slots().stream().map(TimeSlot::toString).toList());
        }
        return response;
    }

    @ExceptionHandler(PaymentGatewayException.class)
    ResponseEntity<ProblemDetail> gateway(PaymentGatewayException e) {
        log.warn("Payment gateway failure: {}", e.getMessage());
        return problem(HttpStatus.BAD_GATEWAY, "Payment provider error", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        if (e instanceof ErrorResponse springError) {
            // Spring's own errors (404 no route, 405 wrong method, 415...) keep their status.
            return ResponseEntity.status(springError.getStatusCode()).body(springError.getBody());
        }
        log.error("Unexpected error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error", "Something went wrong");
    }

    private static String conflictTitle(ConflictException e) {
        if (e instanceof SlotUnavailableException) {
            return "Slot unavailable";
        }
        if (e instanceof HoldExpiredException) {
            return "Hold expired";
        }
        if (e instanceof InvalidStateTransitionException) {
            return "Invalid state transition";
        }
        if (e instanceof IdempotencyConflictException) {
            return "Idempotency conflict";
        }
        return "Conflict";
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String detail) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setTitle(title);
        return ResponseEntity.status(status).body(body);
    }
}
