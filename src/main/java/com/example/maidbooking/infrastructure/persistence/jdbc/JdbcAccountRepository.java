package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAccountRepository implements AccountRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcAccountRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Account save(Account account) {
        jdbc.update("""
                insert into accounts (id, role, mobile, maid_id, status, created_at, data)
                values (?, ?, ?, ?, ?, ?, ?::jsonb)
                on conflict (id) do update set mobile = excluded.mobile, status = excluded.status,
                    data = excluded.data, updated_at = now()
                """, account.id(), account.role().name(), account.mobile(), account.maidId(), account.status().name(),
                Timestamp.from(account.createdAt()), json.write(account));
        return account;
    }

    @Override
    public Optional<Account> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return one("select data from accounts where id = ?", id);
    }

    @Override
    public Optional<Account> findByRoleAndMobile(Role role, String mobile) {
        return one("select data from accounts where role = ? and mobile = ? and status <> 'DELETED'",
                role.name(), mobile);
    }

    @Override
    public Optional<Account> findByMaidId(String maidId) {
        return one("select data from accounts where maid_id = ? order by created_at desc limit 1", maidId);
    }

    @Override
    public List<Account> findAll(Role role) {
        return role == null
                ? jdbc.query("select data from accounts order by created_at desc, id",
                        (rs, n) -> json.read(rs.getString(1), Account.class))
                : jdbc.query("select data from accounts where role = ? order by created_at desc, id",
                        (rs, n) -> json.read(rs.getString(1), Account.class), role.name());
    }

    private Optional<Account> one(String sql, Object... args) {
        return jdbc.query(sql, (rs, n) -> json.read(rs.getString(1), Account.class), args).stream().findFirst();
    }
}
