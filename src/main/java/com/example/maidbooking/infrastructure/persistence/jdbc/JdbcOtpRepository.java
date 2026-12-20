package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.OtpRepository;
import com.example.maidbooking.domain.account.OtpChallenge;
import com.example.maidbooking.domain.account.Role;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcOtpRepository implements OtpRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcOtpRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public OtpChallenge save(OtpChallenge challenge) {
        jdbc.update("""
                insert into otp_challenges (id, role, mobile, created_at, data) values (?, ?, ?, ?, ?::jsonb)
                on conflict (id) do update set data = excluded.data
                """, challenge.id(), challenge.role().name(), challenge.mobile(),
                Timestamp.from(challenge.createdAt()), json.write(challenge));
        return challenge;
    }

    @Override
    public Optional<OtpChallenge> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select data from otp_challenges where id = ?",
                (rs, n) -> json.read(rs.getString(1), OtpChallenge.class), id).stream().findFirst();
    }

    @Override
    public List<OtpChallenge> issuedSince(Role role, String mobile, Instant since) {
        return jdbc.query("""
                        select data from otp_challenges where role = ? and mobile = ? and created_at >= ?
                        order by created_at desc
                        """, (rs, n) -> json.read(rs.getString(1), OtpChallenge.class),
                role.name(), mobile, Timestamp.from(since));
    }
}
