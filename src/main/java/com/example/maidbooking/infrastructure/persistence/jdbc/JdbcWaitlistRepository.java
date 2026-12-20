package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.WaitlistRepository;
import com.example.maidbooking.domain.location.WaitlistEntry;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcWaitlistRepository implements WaitlistRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcWaitlistRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public WaitlistEntry save(WaitlistEntry entry) {
        jdbc.update("insert into waitlist (id, city_key, created_at, data) values (?, ?, ?, ?::jsonb)",
                entry.id(), entry.key(), Timestamp.from(entry.createdAt()), json.write(entry));
        return entry;
    }

    @Override
    public List<WaitlistEntry> findAll() {
        return jdbc.query("select data from waitlist order by created_at, id",
                (rs, n) -> json.read(rs.getString(1), WaitlistEntry.class));
    }
}
