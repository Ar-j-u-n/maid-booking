package com.example.maidbooking.domain.shared;

/** A referenced entity does not exist. {@link #code()} is a stable reason for clients, or null. */
public class NotFoundException extends DomainException {

    private final String code;

    public NotFoundException(String entity, String id) {
        super(entity + " '" + id + "' was not found");
        this.code = null;
    }

    private NotFoundException(String message, String code, boolean coded) {
        super(message);
        this.code = code;
    }

    /** A not-found answer with a machine-readable code, e.g. CITY_UNKNOWN. */
    public static NotFoundException withCode(String message, String code) {
        return new NotFoundException(message, code, true);
    }

    public String code() {
        return code;
    }
}
