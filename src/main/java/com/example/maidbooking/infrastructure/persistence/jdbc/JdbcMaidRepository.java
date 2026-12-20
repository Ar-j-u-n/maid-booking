package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcMaidRepository implements MaidRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcMaidRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Maid save(Maid maid) {
        jdbc.update("""
                insert into maids (id, mobile, data) values (?, ?, ?::jsonb)
                on conflict (id) do update set mobile = excluded.mobile, data = excluded.data, updated_at = now()
                """, maid.id(), maid.profile().mobile(), json.write(maid));
        return maid;
    }

    @Override
    public Optional<Maid> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select data from maids where id = ?", (rs, n) -> json.read(rs.getString(1), Maid.class), id)
                .stream().findFirst();
    }

    @Override
    public List<Maid> findAll() {
        return jdbc.query("select data from maids order by id", (rs, n) -> json.read(rs.getString(1), Maid.class));
    }
}
