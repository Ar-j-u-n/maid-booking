package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.domain.partner.PayoutAccount;
import java.sql.Timestamp;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcPayoutAccountRepository implements PayoutAccountRepository {

    private final JdbcTemplate jdbc;

    public JdbcPayoutAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PayoutAccount> findByMaid(String maidId) {
        return jdbc.query("select maid_id, upi_id, updated_at from payout_accounts where maid_id = ?",
                (rs, n) -> new PayoutAccount(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()),
                maidId).stream().findFirst();
    }

    @Override
    public PayoutAccount save(PayoutAccount account) {
        jdbc.update("""
                insert into payout_accounts (maid_id, upi_id, updated_at) values (?, ?, ?)
                on conflict (maid_id) do update set upi_id = excluded.upi_id, updated_at = excluded.updated_at
                """, account.maidId(), account.upiId(), Timestamp.from(account.updatedAt()));
        return account;
    }
}
