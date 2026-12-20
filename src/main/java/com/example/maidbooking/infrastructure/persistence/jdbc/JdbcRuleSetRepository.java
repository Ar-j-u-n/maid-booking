package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.RuleSetRepository;
import com.example.maidbooking.domain.rules.RuleSet;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcRuleSetRepository implements RuleSetRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcRuleSetRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<RuleSet> findAll() {
        return jdbc.query("select data from rule_sets order by version",
                (rs, n) -> json.read(rs.getString(1), RuleSet.class));
    }

    @Override
    public Optional<RuleSet> findByVersion(int version) {
        return jdbc.query("select data from rule_sets where version = ?",
                (rs, n) -> json.read(rs.getString(1), RuleSet.class), version).stream().findFirst();
    }

    @Override
    public boolean insert(RuleSet rules) {
        return jdbc.update("""
                insert into rule_sets (version, effective_from, created_at, created_by, data)
                values (?, ?, ?, ?, ?::jsonb) on conflict (version) do nothing
                """, rules.version(), Timestamp.from(rules.effectiveFrom()), Timestamp.from(rules.createdAt()),
                rules.createdBy(), json.write(rules)) == 1;
    }
}
