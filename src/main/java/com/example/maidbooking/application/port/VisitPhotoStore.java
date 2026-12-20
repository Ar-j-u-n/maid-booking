package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.photo.VisitPhoto;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Visit photos: what lists and checks need ({@link VisitPhoto}), and the stored picture apart, read only when someone
 * opens it. Kept where every server reaches it (a database in production), since the upload and the look may land on
 * different servers.
 */
public interface VisitPhotoStore {

    /** Keeps a new photo and its picture. */
    void save(VisitPhoto photo, byte[] jpeg);

    Optional<VisitPhoto> find(String photoId);

    /** The visit's photos, oldest first. */
    List<VisitPhoto> ofOccurrence(String occurrenceId);

    /** The picture, or empty when the photo is gone. */
    Optional<byte[]> picture(String photoId);

    /** Removes the photo and its picture; nothing happens if it isn't there. */
    void delete(String photoId);

    /** Removes every photo taken before {@code cutoff}; answers how many. */
    int deleteTakenBefore(Instant cutoff);
}
