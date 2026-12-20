package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** One row per entry; the unique (account, reference) makes a repeated event fail as a whole. */
public final class JdbcLedgerRepository implements LedgerRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcLedgerRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<LedgerEntry> findByAccount(String accountId) {
        return jdbc.query("select data from ledger_entries where account_id = ? order by created_at, id",
                (rs, n) -> json.read(rs.getString(1), LedgerEntry.class), accountId);
    }

    @Override
    public Optional<LedgerEntry> findByReference(String accountId, String reference) {
        return jdbc.query("select data from ledger_entries where account_id = ? and reference = ?",
                (rs, n) -> json.read(rs.getString(1), LedgerEntry.class), accountId, reference).stream().findFirst();
    }

    /** A single multi-row insert: either every row goes in or, on a repeated reference, none does. */
    @Override
    public boolean append(List<LedgerEntry> entries) {
        if (entries.isEmpty()) {
            return true;
        }
        StringBuilder sql = new StringBuilder("insert into ledger_entries (id, account_id, reference, created_at, data) values ");
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            LedgerEntry entry = entries.get(i);
            sql.append(i == 0 ? "" : ", ").append("(?, ?, ?, ?, ?::jsonb)");
            args.add(entry.id());
            args.add(entry.accountId());
            args.add(entry.reference());
            args.add(Timestamp.from(entry.createdAt()));
            args.add(json.write(entry));
        }
        try {
            jdbc.update(sql.toString(), args.toArray());
            return true;
        } catch (DuplicateKeyException repeated) {
            return false;
        }
    }
}
