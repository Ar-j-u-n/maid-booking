package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PhotoProcessor;
import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.PartnerDecision;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.photo.LocationReading;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import com.example.maidbooking.domain.photo.VisitPhoto;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Photos of a visit: the professional takes "before" photos at the door (after "I've arrived", before the start
 * code) and "after" photos when the work is done (while the visit is under way, before "Finish visit"). The visit
 * can't start with fewer before photos, nor finish with fewer after photos, than {@link VisitPhotoRules} asks for
 * ({@link #require}, the {@link VisitPhotoGate} of {@link PartnerJobService}).
 *
 * <p>Every upload is checked by its own bytes (JPEG or PNG, within {@link VisitPhotoRules#maxBytes}), then redrawn by
 * the {@link PhotoProcessor}: the phone's metadata (its location, camera, owner) is dropped, and a band along the
 * bottom states when (the server's clock), where (the phone's reading, flagged when mocked or far from the address)
 * and on which phone it was taken. Those facts are also kept beside the photo ({@link PhotoStamp}).
 *
 * <p>Who sees them: the booking's customer, its professional (their own photos) and admins (with the stamp's facts),
 * through {@link PhotoLinks} that work for minutes. Nobody else learns a photo exists. Photos are deleted
 * {@link VisitPhotoRules#keepDays} after they were taken ({@link #sweep}).
 */
public final class VisitPhotoService implements VisitPhotoGate {

    /** Who is looking: the customer and admins see every photo of the visit; a professional sees their own. */
    public enum Audience { CUSTOMER, PARTNER, ADMIN }

    /** One photo for an app: a link that works for minutes, and the stamp's facts for admins only. */
    public record PhotoView(String id, PhotoKind kind, String url, Instant takenAt, int width, int height,
                            PhotoStamp stamp) {
    }

    /** A visit's photos, oldest first, and the rules the professional's app shows them against. */
    public record PhotosView(List<PhotoView> before, List<PhotoView> after, int minBefore, int minAfter,
                             int maxPerKind) {
    }

    /** An upload: what it is, where the phone said it was (null: it didn't), and which phone. */
    public record Upload(PhotoKind kind, byte[] bytes, LocationReading reading, String device) {
    }

    /** A photo's picture, ready to send. */
    public record Picture(byte[] jpeg, String contentType) {
    }

    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final BookingChangeStore progress;
    private final VisitPhotoStore store;
    private final PhotoProcessor processor;
    private final PhotoLinks links;
    private final LocationIntegrity integrity;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final VisitPhotoRules rules;
    private final Clock clock;
    private final ZoneId zone;

    /** @param zone the market's zone, for the time stamped on a photo */
    public VisitPhotoService(BookingRepository bookings, MaidRepository maids, BookingChangeStore progress,
                             VisitPhotoStore store, PhotoProcessor processor, PhotoLinks links,
                             LocationIntegrity integrity, MaidLockManager locks, AuditTrail audit,
                             VisitPhotoRules rules, Clock clock, ZoneId zone) {
        this.bookings = bookings;
        this.maids = maids;
        this.progress = progress;
        this.store = store;
        this.processor = processor;
        this.links = links;
        this.integrity = integrity;
        this.locks = locks;
        this.audit = audit;
        this.rules = rules;
        this.clock = clock;
        this.zone = zone;
    }

    public VisitPhotoRules rules() {
        return rules;
    }

    // ---- The professional ------------------------------------------------------------------------------------------

    /**
     * Keeps a photo of the visit, stamped, and answers with the visit's photos as its professional sees them. The
     * caller is the booking's professional ({@code Ownership}). 409 {@code PHOTO_NOT_NOW} outside the kind's phase,
     * {@code PHOTO_LIMIT} at {@link VisitPhotoRules#maxPerKind}; 400 on {@code photo} for anything but a JPEG or PNG
     * within the size limit.
     */
    public PhotosView upload(Principal me, String bookingId, String occurrenceId, Upload upload) {
        if (upload.kind() == null) {
            throw ValidationException.field("kind", "Say whether it is a BEFORE or AFTER photo");
        }
        byte[] bytes = upload.bytes();
        if (bytes == null || bytes.length == 0) {
            throw ValidationException.field("photo", "Take a photo first");
        }
        if (bytes.length > rules.maxBytes()) {
            throw ValidationException.field("photo", "Choose a photo under " + rules.maxSizeLabel());
        }
        if (ImageBytes.typeOf(bytes) == null) {
            throw ValidationException.field("photo", "Choose a JPEG or PNG photo");
        }
        // Refuse early, before the work of redrawing it; checked again under the lock before it is kept.
        Booking booking = find(bookingId);
        requireRoom(booking, booking.occurrence(occurrenceId), upload.kind());

        Instant now = clock.instant();
        Integer distance = integrity.distanceMeters(booking, upload.reading());
        LocationReading reading = upload.reading();
        PhotoStamp stamp = new PhotoStamp(now, reading == null ? null : reading.lat(),
                reading == null ? null : reading.lng(), reading == null ? null : reading.accuracyMeters(),
                reading != null && reading.mocked(), distance, integrity.far(distance, reading),
                PhotoDevice.describe(upload.device()));
        Maid maid = maids.findById(booking.maidId()).orElse(null);
        String professional = (maid == null ? "Professional" : maid.name()) + " (" + booking.maidId() + ")";
        PhotoProcessor.Processed picture = processor.stamp(bytes, PhotoStampText.lines(upload.kind(), stamp,
                booking.customer() == null ? null : PhotoStampText.areaOf(booking.customer().address()),
                professional, Labels.reference(booking.id()), zone), rules.maxSide());

        VisitPhoto photo = locks.withLock(booking.maidId(), () -> {
            Booking current = find(bookingId).expireLapsedHolds(clock.instant());
            requireRoom(current, current.occurrence(occurrenceId), upload.kind());
            VisitPhoto made = new VisitPhoto(UUID.randomUUID().toString(), bookingId, occurrenceId,
                    current.maidId(), upload.kind(), picture.jpeg().length, picture.width(), picture.height(), stamp);
            store.save(made, picture.jpeg());
            return made;
        });
        audit.record(me, "VISIT_PHOTO_ADDED", "booking", bookingId, Map.of("occurrenceId", occurrenceId,
                "photoId", photo.id(), "kind", photo.kind().name(), "mocked", String.valueOf(stamp.mocked()),
                "far", String.valueOf(stamp.far())));
        return view(find(bookingId), occurrenceId, Audience.PARTNER);
    }

    /**
     * Removes one of the professional's photos while its phase is still open (409 {@code PHOTO_NOT_NOW} after it):
     * a retake. Someone else's photo, or one of another visit, is a 404.
     */
    public PhotosView delete(Principal me, String bookingId, String occurrenceId, String photoId) {
        Booking first = find(bookingId);
        locks.withLock(first.maidId(), () -> {
            Booking current = find(bookingId).expireLapsedHolds(clock.instant());
            VisitPhoto photo = store.find(photoId)
                    .filter(p -> p.occurrenceId().equals(occurrenceId) && p.bookingId().equals(bookingId)
                            && p.maidId().equals(current.maidId()))
                    .orElseThrow(() -> new NotFoundException("Photo", photoId));
            requirePhase(current, current.occurrence(occurrenceId), photo.kind());
            store.delete(photoId);
            return null;
        });
        audit.record(me, "VISIT_PHOTO_REMOVED", "booking", bookingId,
                Map.of("occurrenceId", occurrenceId, "photoId", photoId));
        return view(find(bookingId), occurrenceId, Audience.PARTNER);
    }

    @Override
    public void require(Booking booking, String occurrenceId, PhotoKind kind) {
        int needed = rules.minimum(kind);
        long taken = store.ofOccurrence(occurrenceId).stream()
                .filter(p -> p.kind() == kind && p.maidId().equals(booking.maidId()))
                .count();
        if (taken >= needed) {
            return;
        }
        String photos = needed + " " + kind.name().toLowerCase(Locale.ROOT)
                + (needed == 1 ? " photo" : " photos");
        throw kind == PhotoKind.BEFORE
                ? new ConflictException("Take at least " + photos + ", then enter the start code",
                "BEFORE_PHOTOS_NEEDED")
                : new ConflictException("Take at least " + photos + " before you finish the visit",
                "AFTER_PHOTOS_NEEDED");
    }

    // ---- Everyone who may see them ---------------------------------------------------------------------------------

    /** The visit's photos for {@code audience}; the caller has already checked they may see the booking. */
    public PhotosView view(Booking booking, String occurrenceId, Audience audience) {
        List<VisitPhoto> photos = store.ofOccurrence(occurrenceId).stream()
                .filter(p -> audience != Audience.PARTNER || p.maidId().equals(booking.maidId()))
                .toList();
        return new PhotosView(views(photos, PhotoKind.BEFORE, audience), views(photos, PhotoKind.AFTER, audience),
                rules.minBefore(), rules.minAfter(), rules.maxPerKind());
    }

    /** The picture behind a link; a wrong, expired or unknown one is a 404, the same as a photo that never was. */
    public Picture open(String photoId, long expires, String signature) {
        if (!links.valid(photoId, expires, signature)) {
            throw new NotFoundException("Photo", photoId);
        }
        return store.picture(photoId).map(bytes -> new Picture(bytes, VisitPhoto.CONTENT_TYPE))
                .orElseThrow(() -> new NotFoundException("Photo", photoId));
    }

    /** Deletes the photos older than {@link VisitPhotoRules#keepDays}. Returns how many. */
    public int sweep() {
        return store.deleteTakenBefore(clock.instant().minus(rules.keep()));
    }

    // ---- Rules -----------------------------------------------------------------------------------------------------

    private List<PhotoView> views(List<VisitPhoto> photos, PhotoKind kind, Audience audience) {
        return photos.stream()
                .filter(p -> p.kind() == kind)
                .map(p -> new PhotoView(p.id(), p.kind(), links.link(p.id()), p.stamp().takenAt(), p.width(),
                        p.height(), audience == Audience.ADMIN ? p.stamp() : null))
                .toList();
    }

    /** The kind's phase is open and the visit has room for another. */
    private void requireRoom(Booking booking, BookingOccurrence occurrence, PhotoKind kind) {
        requirePhase(booking, occurrence, kind);
        long taken = store.ofOccurrence(occurrence.id()).stream()
                .filter(p -> p.kind() == kind && p.maidId().equals(booking.maidId()))
                .count();
        if (taken >= rules.maxPerKind()) {
            throw new ConflictException("You have " + rules.maxPerKind() + " " + kind.name().toLowerCase(
                    Locale.ROOT) + " photos already. Delete one to take another", "PHOTO_LIMIT");
        }
    }

    /** Before photos: at the door, before the start code. After photos: while the visit is under way. */
    private void requirePhase(Booking booking, BookingOccurrence occurrence, PhotoKind kind) {
        if (occurrence.status() == OccurrenceStatus.CANCELLED || occurrence.status() == OccurrenceStatus.EXPIRED) {
            throw new InvalidStateTransitionException("This visit is cancelled", "ALREADY_CANCELLED");
        }
        if (booking.partnerDecision() != PartnerDecision.ACCEPTED) {
            throw new InvalidStateTransitionException("Accept the job first", "NOT_ACCEPTED");
        }
        VisitStatus visit = occurrence.visitStatus();
        if (kind == PhotoKind.BEFORE) {
            if (visit != VisitStatus.SCHEDULED) {
                throw new ConflictException("The visit has started, so before photos can't change now",
                        "PHOTO_NOT_NOW");
            }
            if (!arrived(booking, occurrence)) {
                throw new ConflictException("Tap I've arrived first, then take the before photos", "PHOTO_NOT_NOW");
            }
        } else if (visit == VisitStatus.SCHEDULED) {
            throw new ConflictException("Start the visit first, then take the after photos", "PHOTO_NOT_NOW");
        } else if (visit == VisitStatus.COMPLETED) {
            throw new ConflictException("The visit is finished, so its photos can't change now", "PHOTO_NOT_NOW");
        }
    }

    private boolean arrived(Booking booking, BookingOccurrence occurrence) {
        return progress.progress(occurrence.id())
                .filter(p -> p.belongsTo(booking.maidId()))
                .map(p -> p.step() == VisitProgress.Step.ARRIVED)
                .orElse(false);
    }

    private Booking find(String bookingId) {
        return bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }
}
