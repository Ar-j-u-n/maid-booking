package com.example.maidbooking.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Who may call an endpoint. Every controller declares it, on the class or on a method (the method wins).
 *
 * <p>{@link AuthInterceptor} reads it from the handler Spring has already chosen for the request, never from the
 * URL text, so another spelling of the same path ({@code /admin;x/...}, {@code /%61dmin/...}) gets the same
 * answer. A handler without it is refused, and {@code AccessRulesTest} fails the build if one is missing.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Access {

    Level value();

    enum Level {
        /** Anyone: sign-in itself, the city list, prices, reading professionals. */
        PUBLIC,
        /** Anyone; a valid token adds the caller's own data. A stale token is ignored, not refused. */
        OPTIONAL,
        /** Any signed-in account. */
        SIGNED_IN,
        /** Customers; admins may read (GET). */
        CUSTOMER,
        /** Professionals; admins may read (GET). */
        PARTNER,
        /** Admins only, even when sign-in is not enforced. */
        ADMIN,
        /** The old sign-in by number alone: refused while sign-in is enforced. */
        LEGACY,
    }
}
