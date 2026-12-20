package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.VisitLocationStore;
import com.example.maidbooking.domain.change.VisitLocation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@link VisitLocationStore} in PostgreSQL: one row per visit in {@code visit_locations} (V13). */
public final class JdbcVisitLocationStore implements VisitLocationStore {

    private static final String COLUMNS = "occurrence_id, booking_id, maid_id, lat, lng, accuracy_m, recorded_at";

    private final JdbcTemplate jdbc;

    public JdbcVisitLocationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(VisitLocation p) {
        jdbc.update("insert into visit_locations (" + COLUMNS + ") values (?, ?, ?, ?, ?, ?, ?)"
                        + " on conflict (occurrence_id) do update set booking_id = excluded.booking_id,"
                        + " maid_id = excluded.maid_id, lat = excluded.lat, lng = excluded.lng,"
                        + " accuracy_m = excluded.accuracy_m, recorded_at = excluded.recorded_at",
                p.occurrenceId(), p.bookingId(), p.maidId(), p.lat(), p.lng(), p.accuracyMeters(),
                Timestamp.from(p.recordedAt()));
    }

    @Override
    public Optional<VisitLocation> find(String occurrenceId) {
        return jdbc.query("select " + COLUMNS + " from visit_locations where occurrence_id = ?", JdbcVisitLocationStore::row,
                occurrenceId).stream().findFirst();
    }

    @Override
    public List<VisitLocation> ofBooking(String bookingId) {
        return jdbc.query("select " + COLUMNS + " from visit_locations where booking_id = ?", JdbcVisitLocationStore::row,
                bookingId);
    }

    @Override
    public List<VisitLocation> all() {
        return jdbc.query("select " + COLUMNS + " from visit_locations", JdbcVisitLocationStore::row);
    }

    @Override
    public void delete(String occurrenceId) {
        jdbc.update("delete from visit_locations where occurrence_id = ?", occurrenceId);
    }

    private static VisitLocation row(ResultSet rs, int n) throws SQLException {
        Double accuracy = rs.getObject("accuracy_m", Double.class);
        return new VisitLocation(rs.getString("occurrence_id"), rs.getString("booking_id"), rs.getString("maid_id"),
                rs.getDouble("lat"), rs.getDouble("lng"), accuracy,
                rs.getTimestamp("recorded_at").toInstant());
    }
}
