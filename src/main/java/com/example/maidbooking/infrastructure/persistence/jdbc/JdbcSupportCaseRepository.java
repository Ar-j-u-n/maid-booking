package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.domain.support.SupportCase;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcSupportCaseRepository implements SupportCaseRepository {

    private static final String NEWEST_FIRST = " order by opened_at desc, id";

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcSupportCaseRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public SupportCase save(SupportCase c) {
        jdbc.update("""
                insert into support_cases (id, customer_id, booking_id, status, opened_at, data)
                values (?, ?, ?, ?, ?, ?::jsonb)
                on conflict (id) do update set status = excluded.status, data = excluded.data
                """, c.id(), c.customerId(), c.bookingId(), c.status().name(), Timestamp.from(c.openedAt()),
                json.write(c));
        return c;
    }

    @Override
    public Optional<SupportCase> findById(String id) {
        return query("select data from support_cases where id = ?", id).stream().findFirst();
    }

    @Override
    public List<SupportCase> findByCustomer(String customerId) {
        return query("select data from support_cases where customer_id = ?" + NEWEST_FIRST, customerId);
    }

    @Override
    public List<SupportCase> findByBooking(String bookingId) {
        return query("select data from support_cases where booking_id = ?" + NEWEST_FIRST, bookingId);
    }

    @Override
    public List<SupportCase> findAll() {
        return query("select data from support_cases" + NEWEST_FIRST);
    }

    private List<SupportCase> query(String sql, Object... args) {
        return jdbc.query(sql, (rs, n) -> json.read(rs.getString(1), SupportCase.class), args);
    }
}
