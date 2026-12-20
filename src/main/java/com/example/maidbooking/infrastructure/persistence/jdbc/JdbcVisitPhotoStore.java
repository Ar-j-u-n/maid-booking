package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import com.example.maidbooking.domain.photo.VisitPhoto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link VisitPhotoStore} in PostgreSQL: one row per photo in {@code visit_photos} (V16), the picture as {@code bytea}
 * beside the stamp's facts. Lists never read the picture column.
 */
public final class JdbcVisitPhotoStore implements VisitPhotoStore {

    private static final String COLUMNS = "id, booking_id, occurrence_id, maid_id, kind, size_bytes, width, height,"
            + " taken_at, lat, lng, accuracy_m, mocked, distance_m, far, device";

    private final JdbcTemplate jdbc;

    public JdbcVisitPhotoStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(VisitPhoto p, byte[] jpeg) {
        PhotoStamp s = p.stamp();
        jdbc.update("insert into visit_photos (" + COLUMNS + ", picture)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                p.id(), p.bookingId(), p.occurrenceId(), p.maidId(), p.kind().name(), p.size(), p.width(),
                p.height(), Timestamp.from(s.takenAt()), s.lat(), s.lng(), s.accuracyMeters(), s.mocked(),
                s.distanceMeters(), s.far(), s.device(), jpeg);
    }

    @Override
    public Optional<VisitPhoto> find(String photoId) {
        return jdbc.query("select " + COLUMNS + " from visit_photos where id = ?", JdbcVisitPhotoStore::row, photoId)
                .stream().findFirst();
    }

    @Override
    public List<VisitPhoto> ofOccurrence(String occurrenceId) {
        return jdbc.query("select " + COLUMNS + " from visit_photos where occurrence_id = ? order by taken_at, id",
                JdbcVisitPhotoStore::row, occurrenceId);
    }

    @Override
    public Optional<byte[]> picture(String photoId) {
        return jdbc.query("select picture from visit_photos where id = ?", (rs, n) -> rs.getBytes("picture"), photoId)
                .stream().findFirst();
    }

    @Override
    public void delete(String photoId) {
        jdbc.update("delete from visit_photos where id = ?", photoId);
    }

    @Override
    public int deleteTakenBefore(Instant cutoff) {
        return jdbc.update("delete from visit_photos where taken_at < ?", Timestamp.from(cutoff));
    }

    private static VisitPhoto row(ResultSet rs, int n) throws SQLException {
        PhotoStamp stamp = new PhotoStamp(rs.getTimestamp("taken_at").toInstant(),
                rs.getObject("lat", Double.class), rs.getObject("lng", Double.class),
                rs.getObject("accuracy_m", Double.class), rs.getBoolean("mocked"),
                rs.getObject("distance_m", Integer.class), rs.getBoolean("far"), rs.getString("device"));
        return new VisitPhoto(rs.getString("id"), rs.getString("booking_id"), rs.getString("occurrence_id"),
                rs.getString("maid_id"), PhotoKind.valueOf(rs.getString("kind")), rs.getLong("size_bytes"),
                rs.getInt("width"), rs.getInt("height"), stamp);
    }
}
