package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Money taken off one visit by a coupon or a Pass. The platform pays for it: the professional is paid as if the
 * customer had paid the full price.
 *
 * @param kind   where it came from
 * @param ref    the coupon's code, or the Pass's id
 * @param label  how the bill and the booking show it, e.g. "Coupon WELCOME50" or "Pass visit"
 * @param amount how much lower the visit's total is, GST included; never negative
 */
public record Discount(Kind kind, String ref, String label, BigDecimal amount) {

    public enum Kind { COUPON, PASS }

    public Discount {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() < 0) {
            throw new ValidationException("A discount can't be negative");
        }
    }

    public boolean is(Kind kind, String ref) {
        return this.kind == kind && this.ref.equals(ref);
    }
}
