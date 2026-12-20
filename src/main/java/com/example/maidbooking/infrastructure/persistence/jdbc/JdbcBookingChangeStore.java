package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.change.Reschedule;
import com.example.maidbooking.domain.change.VisitProgress;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@link BookingChangeStore} in PostgreSQL: one row per record in {@code booking_changes}, by kind. */
public final class JdbcBookingChangeStore implements BookingChangeStore {

    private static final String PROGRESS = "progress";
    private static final String EXTENSION = "extension";
    private static final String RESCHEDULE = "reschedule";
    private static final String RECOVERY = "recovery";

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcBookingChangeStore(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public VisitProgress save(VisitProgress progress) {
        Instant at = progress.onTheWayAt() != null ? progress.onTheWayAt()
                : progress.arrivedAt() != null ? progress.arrivedAt() : Instant.EPOCH;
        upsert(PROGRESS, progress.occurrenceId(), progress.bookingId(), at, false, progress);
        return progress;
    }

    @Override
    public Optional<VisitProgress> progress(String occurrenceId) {
        return one(PROGRESS, occurrenceId, VisitProgress.class);
    }

    @Override
    public List<VisitProgress> progressOf(String bookingId) {
        return of(PROGRESS, bookingId, VisitProgress.class);
    }

    @Override
    public Extension save(Extension extension) {
        upsert(EXTENSION, extension.id(), extension.bookingId(), extension.requestedAt(), extension.isPending(),
                extension);
        return extension;
    }

    @Override
    public Optional<Extension> extension(String id) {
        return one(EXTENSION, id, Extension.class);
    }

    @Override
    public List<Extension> extensionsOf(String bookingId) {
        return of(EXTENSION, bookingId, Extension.class);
    }

    @Override
    public List<Extension> pendingExtensions() {
        return open(EXTENSION, Extension.class);
    }

    @Override
    public Reschedule save(Reschedule reschedule) {
        upsert(RESCHEDULE, reschedule.id(), reschedule.bookingId(), reschedule.at(), false, reschedule);
        return reschedule;
    }

    @Override
    public List<Reschedule> reschedulesOf(String bookingId) {
        return of(RESCHEDULE, bookingId, Reschedule.class);
    }

    @Override
    public Recovery save(Recovery recovery) {
        upsert(RECOVERY, recovery.id(), recovery.bookingId(), recovery.createdAt(), recovery.isOpen(), recovery);
        return recovery;
    }

    @Override
    public Optional<Recovery> recovery(String id) {
        return one(RECOVERY, id, Recovery.class);
    }

    @Override
    public List<Recovery> recoveriesOf(String bookingId) {
        return of(RECOVERY, bookingId, Recovery.class);
    }

    @Override
    public List<Recovery> openRecoveries() {
        return open(RECOVERY, Recovery.class);
    }

    private void upsert(String kind, String id, String bookingId, Instant at, boolean open, Object value) {
        jdbc.update("""
                insert into booking_changes (kind, id, booking_id, created_at, open, data)
                values (?, ?, ?, ?, ?, ?::jsonb)
                on conflict (kind, id) do update set open = excluded.open, data = excluded.data
                """, kind, id, bookingId, Timestamp.from(at), open, json.write(value));
    }

    private <T> Optional<T> one(String kind, String id, Class<T> type) {
        return jdbc.query("select data from booking_changes where kind = ? and id = ?",
                (rs, n) -> json.read(rs.getString(1), type), kind, id).stream().findFirst();
    }

    private <T> List<T> of(String kind, String bookingId, Class<T> type) {
        return jdbc.query("select data from booking_changes where kind = ? and booking_id = ? order by created_at, id",
                (rs, n) -> json.read(rs.getString(1), type), kind, bookingId);
    }

    private <T> List<T> open(String kind, Class<T> type) {
        return jdbc.query("select data from booking_changes where kind = ? and open order by created_at, id",
                (rs, n) -> json.read(rs.getString(1), type), kind);
    }
}
