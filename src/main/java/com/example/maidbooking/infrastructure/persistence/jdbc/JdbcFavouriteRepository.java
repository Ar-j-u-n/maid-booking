package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.FavouriteRepository;
import com.example.maidbooking.domain.relationship.Favourite;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcFavouriteRepository implements FavouriteRepository {

    private final JdbcTemplate jdbc;

    public JdbcFavouriteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(Favourite favourite) {
        jdbc.update("""
                insert into favourites (customer_id, maid_id, added_at) values (?, ?, ?)
                on conflict (customer_id, maid_id) do nothing
                """, favourite.customerId(), favourite.maidId(), Timestamp.from(favourite.addedAt()));
    }

    @Override
    public void remove(String customerId, String maidId) {
        jdbc.update("delete from favourites where customer_id = ? and maid_id = ?", customerId, maidId);
    }

    @Override
    public List<Favourite> findByCustomer(String customerId) {
        return jdbc.query("select customer_id, maid_id, added_at from favourites where customer_id = ? "
                        + "order by added_at desc",
                (rs, n) -> new Favourite(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()),
                customerId);
    }
}
