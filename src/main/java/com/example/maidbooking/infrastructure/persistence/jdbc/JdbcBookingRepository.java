package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcBookingRepository implements BookingRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcBookingRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Booking save(Booking booking) {
        Instant firstStart = booking.occurrences().get(0).slot().start();
        Instant lastEnd = booking.occurrences().stream().map(o -> o.slot().end())
                .max(Comparator.naturalOrder()).orElse(firstStart);
        jdbc.update("""
                insert into bookings (id, maid_id, customer_id, first_start, last_end, created_at, rule_version, data)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                on conflict (id) do update set maid_id = excluded.maid_id, customer_id = excluded.customer_id, first_start = excluded.first_start,
                    last_end = excluded.last_end, data = excluded.data, updated_at = now()
                """, booking.id(), booking.maidId(), booking.customerId(), Timestamp.from(firstStart),
                Timestamp.from(lastEnd), Timestamp.from(booking.createdAt()), booking.ruleVersion(), json.write(booking));
        return booking;
    }

    @Override
    public Optional<Booking> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select data from bookings where id = ?", (rs, n) -> read(rs.getString(1)), id)
                .stream().findFirst();
    }

    @Override
    public List<Booking> findAll() {
        return jdbc.query("select data from bookings order by created_at", (rs, n) -> read(rs.getString(1)));
    }

    @Override
    public List<TimeSlot> findActiveSlots(String maidId, TimeSlot range, Instant now) {
        return jdbc.query("""
                        select data from bookings
                        where maid_id = ? and first_start < ? and last_end > ?
                        """, (rs, n) -> read(rs.getString(1)), maidId,
                        Timestamp.from(range.end()), Timestamp.from(range.start()))
                .stream()
                .flatMap(booking -> booking.activeSlots(now).stream())
                .filter(range::overlaps)
                .toList();
    }

    private Booking read(String data) {
        return json.read(data, Booking.class);
    }
}
