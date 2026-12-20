package com.example.maidbooking.domain.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The input itself is wrong (missing field, end before start, a date in the past...). A form's errors can be
 * given per field ({@link #fieldErrors()}, field name to a sentence the app shows next to it); the message is
 * then the first of them.
 */
public class ValidationException extends DomainException {

    private final Map<String, String> fieldErrors;

    public ValidationException(String message) {
        super(message);
        this.fieldErrors = Map.of();
    }

    /** @param fieldErrors field name to message, in the order the form shows them; at least one */
    public ValidationException(Map<String, String> fieldErrors) {
        super(fieldErrors.values().iterator().next());
        this.fieldErrors = Collections.unmodifiableMap(new LinkedHashMap<>(fieldErrors));
    }

    /** One field's error. */
    public static ValidationException field(String field, String message) {
        return new ValidationException(Map.of(field, message));
    }

    /** Field name to message; empty when the error isn't about one field. */
    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }
}
