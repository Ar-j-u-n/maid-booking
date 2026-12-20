package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.domain.promo.Coupon;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcCouponRepository implements CouponRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcCouponRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<Coupon> findByCode(String code) {
        return jdbc.query("select data from coupons where code = ?",
                (rs, n) -> json.read(rs.getString(1), Coupon.class), code).stream().findFirst();
    }

    @Override
    public List<Coupon> findAll() {
        return jdbc.query("select data from coupons order by created_at desc",
                (rs, n) -> json.read(rs.getString(1), Coupon.class));
    }

    @Override
    public Coupon save(Coupon coupon) {
        jdbc.update("""
                insert into coupons (code, created_at, data) values (?, ?, ?::jsonb)
                on conflict (code) do update set data = excluded.data
                """, coupon.code(), Timestamp.from(coupon.createdAt()), json.write(coupon));
        return coupon;
    }
}
