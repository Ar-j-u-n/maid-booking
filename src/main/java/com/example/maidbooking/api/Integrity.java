package com.example.maidbooking.api;

import com.example.maidbooking.domain.integrity.IntegrityAction;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a handler as an {@link IntegrityAction}: {@link IntegrityInterceptor} hands each call to the
 * {@code IntegrityGuard}, which does what {@code integrity.actions} says for it (off, record or block).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Integrity {

    IntegrityAction value();
}
