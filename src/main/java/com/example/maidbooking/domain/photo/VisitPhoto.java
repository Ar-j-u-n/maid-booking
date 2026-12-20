package com.example.maidbooking.domain.photo;

import java.util.Objects;

/**
 * A photo a professional took at a visit ({@code occurrenceId}), before or after the work. The picture itself is kept
 * apart (it is only read when someone opens it); this is what lists and checks need. The stored picture is always the
 * server's own JPEG of {@code width} × {@code height} pixels and {@code size} bytes: re-encoded without the phone's
 * metadata and stamped with {@code stamp}.
 */
public record VisitPhoto(String id, String bookingId, String occurrenceId, String maidId, PhotoKind kind, long size,
                         int width, int height, PhotoStamp stamp) {

    /** Every stored visit photo is a JPEG the server wrote. */
    public static final String CONTENT_TYPE = "image/jpeg";

    public VisitPhoto {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(occurrenceId, "occurrenceId");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(stamp, "stamp");
    }
}
