package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcDeviceRepository implements DeviceRepository {

    private final JdbcTemplate jdbc;

    public JdbcDeviceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Device save(Device device) {
        jdbc.update("""
                insert into devices (token, platform, account_id, session_id, registered_at) values (?, ?, ?, ?, ?)
                on conflict (token) do update set platform = excluded.platform, account_id = excluded.account_id,
                    session_id = excluded.session_id, registered_at = excluded.registered_at
                """, device.token(), device.platform().name(), device.accountId(), device.sessionId(),
                Timestamp.from(device.registeredAt()));
        return device;
    }

    @Override
    public Optional<Device> findByToken(String token) {
        return jdbc.query("select * from devices where token = ?", JdbcDeviceRepository::read, token).stream()
                .findFirst();
    }

    @Override
    public List<Device> findByAccount(String accountId) {
        return jdbc.query("select * from devices where account_id = ? order by registered_at",
                JdbcDeviceRepository::read, accountId);
    }

    @Override
    public void delete(String token) {
        jdbc.update("delete from devices where token = ?", token);
    }

    private static Device read(ResultSet rs, int row) throws SQLException {
        return new Device(rs.getString("token"), DevicePlatform.valueOf(rs.getString("platform")),
                rs.getString("account_id"), rs.getString("session_id"), rs.getTimestamp("registered_at").toInstant());
    }
}
