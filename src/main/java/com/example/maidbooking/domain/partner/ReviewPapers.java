package com.example.maidbooking.domain.partner;

import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * What a professional sends for review besides their application: a photo of an ID document and up to two
 * references. The photo's bytes live in the document store under {@link IdPhoto#storageKey()}, a random name that is
 * never shown to anyone.
 */
public record ReviewPapers(String maidId, IdPhoto idPhoto, List<Reference> references, Instant updatedAt) {

    public static final int MAX_REFERENCES = 2;

    /** The ID photo's details. {@code contentType} is image/jpeg or image/png, read from the bytes themselves. */
    public record IdPhoto(String storageKey, String contentType, long size, Instant uploadedAt) {
        public IdPhoto {
            Objects.requireNonNull(storageKey, "storageKey");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(uploadedAt, "uploadedAt");
        }
    }

    /** Someone who can vouch for the professional's work: a name and a 10-digit mobile number. */
    public record Reference(String name, String mobile) {
        public Reference {
            String cleaned = name == null ? "" : name.strip();
            if (cleaned.length() < 2 || cleaned.length() > 60 || cleaned.chars().anyMatch(Character::isDigit)) {
                throw ValidationException.field("references", "Give each reference's full name, 2 to 60 letters");
            }
            name = cleaned;
            try {
                mobile = MobileNumbers.normalize(mobile, "mobile");
            } catch (ValidationException e) {
                throw ValidationException.field("references", "Give each reference's 10-digit mobile number");
            }
        }
    }

    public ReviewPapers {
        Objects.requireNonNull(maidId, "maidId");
        references = references == null ? List.of() : List.copyOf(references);
        if (references.size() > MAX_REFERENCES) {
            throw ValidationException.field("references", "Add at most " + MAX_REFERENCES + " references");
        }
        if (references.stream().map(Reference::mobile).distinct().count() < references.size()) {
            throw ValidationException.field("references", "Give two different people as references");
        }
    }

    public static ReviewPapers none(String maidId) {
        return new ReviewPapers(maidId, null, List.of(), null);
    }

    public ReviewPapers withIdPhoto(IdPhoto photo, Instant now) {
        return new ReviewPapers(maidId, photo, references, now);
    }

    public ReviewPapers withReferences(List<Reference> newReferences, Instant now) {
        return new ReviewPapers(maidId, idPhoto, newReferences, now);
    }
}
