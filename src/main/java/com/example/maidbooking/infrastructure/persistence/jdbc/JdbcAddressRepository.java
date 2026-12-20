package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.domain.location.Address;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAddressRepository implements AddressRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcAddressRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Address save(Address address) {
        jdbc.update("""
                insert into addresses (id, account_id, created_at, data) values (?, ?, ?, ?::jsonb)
                on conflict (id) do update set data = excluded.data, updated_at = now()
                """, address.id(), address.accountId(), Timestamp.from(address.createdAt()), json.write(address));
        return address;
    }

    @Override
    public Optional<Address> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select data from addresses where id = ?",
                (rs, n) -> json.read(rs.getString(1), Address.class), id).stream().findFirst();
    }

    @Override
    public List<Address> findByAccountId(String accountId) {
        return jdbc.query("select data from addresses where account_id = ? order by created_at, id",
                (rs, n) -> json.read(rs.getString(1), Address.class), accountId);
    }

    @Override
    public void delete(String id) {
        jdbc.update("delete from addresses where id = ?", id);
    }

    @Override
    public void deleteByAccountId(String accountId) {
        jdbc.update("delete from addresses where account_id = ?", accountId);
    }
}
