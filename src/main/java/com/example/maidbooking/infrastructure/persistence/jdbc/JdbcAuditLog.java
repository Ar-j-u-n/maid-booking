package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.domain.account.AuditEntry;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAuditLog implements AuditLog {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcAuditLog(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void append(AuditEntry entry) {
        jdbc.update("""
                insert into audit_log (id, at, actor_id, action, target_type, target_id, data)
                values (?, ?, ?, ?, ?, ?, ?::jsonb)
                """, entry.id(), Timestamp.from(entry.at()), entry.actorId(), entry.action(), entry.targetType(),
                entry.targetId(), json.write(entry));
    }

    @Override
    public List<AuditEntry> recent(int limit, String targetId, String actorId) {
        StringBuilder sql = new StringBuilder("select data from audit_log where true");
        List<Object> args = new ArrayList<>();
        if (targetId != null) {
            sql.append(" and target_id = ?");
            args.add(targetId);
        }
        if (actorId != null) {
            sql.append(" and actor_id = ?");
            args.add(actorId);
        }
        sql.append(" order by seq desc limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, n) -> json.read(rs.getString(1), AuditEntry.class), args.toArray());
    }
}
