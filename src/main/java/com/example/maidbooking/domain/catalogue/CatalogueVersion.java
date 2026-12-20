package com.example.maidbooking.domain.catalogue;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.Objects;

/**
 * One published version of the catalogue. Versions are never edited: an admin's change is the next version, in force
 * at once. Bookings keep the names, lengths and prices they were sold with, so a change never alters them.
 *
 * @param createdBy the admin's account, or "system" for the catalogue the service started with
 */
public record CatalogueVersion(int version, Instant createdAt, String createdBy, String note, Catalogue catalogue) {

    public CatalogueVersion {
        if (version < 1) {
            throw new ValidationException("Catalogue versions start at 1");
        }
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(catalogue, "catalogue");
        note = note == null ? "" : note.strip();
        if (note.length() > 280) {
            throw new ValidationException("The note must be 280 characters or fewer");
        }
    }
}
