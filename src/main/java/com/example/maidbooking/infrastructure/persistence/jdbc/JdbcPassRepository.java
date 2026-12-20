package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.PassRepository;
import com.example.maidbooking.domain.promo.Pass;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcPassRepository implements PassRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcPassRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<Pass> findByCustomer(String customerId) {
        return jdbc.query("select data from passes where customer_id = ? order by purchased_at desc",
                (rs, n) -> json.read(rs.getString(1), Pass.class), customerId);
    }

    @Override
    public Pass save(Pass pass) {
        jdbc.update("""
                insert into passes (id, customer_id, purchased_at, data) values (?, ?, ?, ?::jsonb)
                on conflict (id) do nothing
                """, pass.id(), pass.customerId(), Timestamp.from(pass.purchasedAt()), json.write(pass));
        return pass;
    }
}
