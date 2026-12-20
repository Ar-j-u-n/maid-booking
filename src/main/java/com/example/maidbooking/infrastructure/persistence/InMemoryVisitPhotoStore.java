package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.photo.VisitPhoto;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** {@link VisitPhotoStore} in the process: gone on restart, and known only to this server. */
public final class InMemoryVisitPhotoStore implements VisitPhotoStore {

    private record Kept(VisitPhoto photo, byte[] jpeg) {
    }

    private final Map<String, Kept> photos = new ConcurrentHashMap<>();

    @Override
    public void save(VisitPhoto photo, byte[] jpeg) {
        photos.put(photo.id(), new Kept(photo, jpeg.clone()));
    }

    @Override
    public Optional<VisitPhoto> find(String photoId) {
        return Optional.ofNullable(photos.get(photoId)).map(Kept::photo);
    }

    @Override
    public List<VisitPhoto> ofOccurrence(String occurrenceId) {
        return photos.values().stream()
                .map(Kept::photo)
                .filter(p -> p.occurrenceId().equals(occurrenceId))
                .sorted(Comparator.comparing((VisitPhoto p) -> p.stamp().takenAt()).thenComparing(VisitPhoto::id))
                .toList();
    }

    @Override
    public Optional<byte[]> picture(String photoId) {
        return Optional.ofNullable(photos.get(photoId)).map(k -> k.jpeg().clone());
    }

    @Override
    public void delete(String photoId) {
        photos.remove(photoId);
    }

    @Override
    public int deleteTakenBefore(Instant cutoff) {
        List<String> old = photos.values().stream()
                .filter(k -> k.photo().stamp().takenAt().isBefore(cutoff))
                .map(k -> k.photo().id())
                .toList();
        old.forEach(photos::remove);
        return old.size();
    }
}
