package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.ReferralRepository;
import com.example.maidbooking.domain.wallet.Referral;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcReferralRepository implements ReferralRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcReferralRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<String> codeOf(String accountId) {
        return jdbc.queryForList("select code from referral_codes where account_id = ?", String.class, accountId)
                .stream().findFirst();
    }

    @Override
    public Optional<String> ownerOfCode(String code) {
        return jdbc.queryForList("select account_id from referral_codes where code = ?", String.class, code)
                .stream().findFirst();
    }

    @Override
    public boolean saveCode(String accountId, String code) {
        try {
            return jdbc.update("insert into referral_codes (account_id, code) values (?, ?)", accountId, code) == 1;
        } catch (DuplicateKeyException taken) {
            return false;
        }
    }

    @Override
    public Optional<Referral> findByReferee(String refereeId) {
        return jdbc.query("select data from referrals where referee_id = ?",
                (rs, n) -> json.read(rs.getString(1), Referral.class), refereeId).stream().findFirst();
    }

    @Override
    public List<Referral> findByReferrer(String referrerId) {
        return jdbc.query("select data from referrals where referrer_id = ? order by claimed_at",
                (rs, n) -> json.read(rs.getString(1), Referral.class), referrerId);
    }

    @Override
    public boolean insert(Referral referral) {
        try {
            return jdbc.update("""
                    insert into referrals (referee_id, referrer_id, claimed_at, data) values (?, ?, ?, ?::jsonb)
                    """, referral.refereeId(), referral.referrerId(), Timestamp.from(referral.claimedAt()),
                    json.write(referral)) == 1;
        } catch (DuplicateKeyException already) {
            return false;
        }
    }

    @Override
    public void update(Referral referral) {
        jdbc.update("update referrals set data = ?::jsonb where referee_id = ?", json.write(referral),
                referral.refereeId());
    }
}
