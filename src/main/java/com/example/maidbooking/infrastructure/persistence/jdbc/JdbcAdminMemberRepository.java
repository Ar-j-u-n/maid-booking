package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.AdminMemberRepository;
import com.example.maidbooking.domain.admin.AdminMember;
import com.example.maidbooking.domain.admin.AdminRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAdminMemberRepository implements AdminMemberRepository {

    private final JdbcTemplate jdbc;

    public JdbcAdminMemberRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<AdminMember> findByAccount(String accountId) {
        return jdbc.query("select account_id, role, set_by, set_at from admin_members where account_id = ?",
                JdbcAdminMemberRepository::map, accountId).stream().findFirst();
    }

    @Override
    public List<AdminMember> findAll() {
        return jdbc.query("select account_id, role, set_by, set_at from admin_members order by set_at",
                JdbcAdminMemberRepository::map);
    }

    @Override
    public AdminMember save(AdminMember member) {
        jdbc.update("""
                insert into admin_members (account_id, role, set_by, set_at) values (?, ?, ?, ?)
                on conflict (account_id) do update set role = excluded.role, set_by = excluded.set_by,
                    set_at = excluded.set_at
                """, member.accountId(), member.role().name(), member.setBy(), Timestamp.from(member.setAt()));
        return member;
    }

    @Override
    public void delete(String accountId) {
        jdbc.update("delete from admin_members where account_id = ?", accountId);
    }

    private static AdminMember map(ResultSet rs, int row) throws SQLException {
        return new AdminMember(rs.getString(1), AdminRole.valueOf(rs.getString(2)), rs.getString(3),
                rs.getTimestamp(4).toInstant());
    }
}
